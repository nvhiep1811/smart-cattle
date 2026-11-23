package com.smartcattle.core_service.domain.ai_settings.repository;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.ai_settings.dto.FarmAiDtos.*;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementUsageRepository;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.integration.ai.credentials.FarmAiCredentialCipher.CredentialBinding;
import com.smartcattle.core_service.integration.ai.credentials.FarmAiCredentialCipher.EncryptedCredential;
import com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.Provider;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository @RequiredArgsConstructor
public class FarmAiRepository {
    public record Authority(long tokenVersion, FarmRole role) { }
    public record StoredCredential(UUID id, UUID farmId, Provider provider, long revision, long storageRevision,
                                    KeyStatus status, EncryptedCredential envelope, Instant updatedAt) {
        public CredentialBinding binding() { return new CredentialBinding(farmId, provider, id, revision); }
        public CredentialMetadata metadata() { return new CredentialMetadata(provider, revision, status, updatedAt); }
        @Override public String toString() { return "StoredCredential[redacted]"; }
    }
    private final JdbcTemplate jdbc;
    private final EntitlementUsageRepository usage;
    public void lockAuthority(UUID farm, UUID actor) {
        usage.lockWorkerFarms(actor, farm);
        jdbc.query("SELECT id FROM users WHERE id=? FOR SHARE", (rs, n) -> rs.getObject(1, UUID.class), actor);
        jdbc.query("SELECT id FROM farm_memberships WHERE farm_id=? AND user_id=? FOR SHARE", (rs, n) -> rs.getObject(1, UUID.class), farm, actor);
    }
    public long authority(UUID farm, UUID actor, boolean owner) {
        return currentAuthority(farm, actor, owner).tokenVersion();
    }
    public Authority currentAuthority(UUID farm, UUID actor, boolean owner) {
        var versions = jdbc.query("""
                SELECT u.token_version,m.farm_role FROM users u JOIN farm_memberships m ON m.user_id=u.id JOIN farms f ON f.id=m.farm_id
                WHERE u.id=? AND f.id=? AND u.enabled AND u.email_verified AND f.status='ACTIVE' AND m.status='ACTIVE'
                    AND (?=false OR m.farm_role='FARM_OWNER')
                """, (rs, n) -> new Authority(rs.getLong(1), FarmRole.valueOf(rs.getString(2))), actor, farm, owner);
        if (versions.size() != 1) throw new AppException(ErrorCode.FORBIDDEN);
        return versions.getFirst();
    }
    public Map<Provider, CredentialBinding> bindings(UUID farm) {
        return jdbc.query("SELECT id,provider,revision FROM farm_ai_provider_keys WHERE farm_id=? AND status='CONFIGURED'",
                (rs, n) -> new CredentialBinding(farm, Provider.valueOf(rs.getString("provider")), rs.getObject("id", UUID.class), rs.getLong("revision")), farm)
                .stream().collect(Collectors.toUnmodifiableMap(CredentialBinding::provider, value -> value));
    }
    public Policy policy(UUID farm) {
        return jdbc.query("SELECT farm_id,mode,revision,platform_fallback_consent FROM farm_ai_policies WHERE farm_id=?",
                (rs, n) -> new Policy(farm, Mode.valueOf(rs.getString("mode")), rs.getLong("revision"), rs.getBoolean("platform_fallback_consent")), farm)
                .stream().findFirst().orElse(new Policy(farm, Mode.PLATFORM, 0, false));
    }
    public void changePolicy(UUID farm, UUID actor, Mode mode, boolean consent) {
        jdbc.update("""
                INSERT INTO farm_ai_policies(farm_id,mode,revision,platform_fallback_consent,consent_actor_id,consent_at,updated_by)
                VALUES (?,?,1,?,CASE WHEN ? THEN ?::uuid ELSE NULL END,CASE WHEN ? THEN clock_timestamp() ELSE NULL END,?)
                ON CONFLICT(farm_id) DO UPDATE SET mode=excluded.mode,revision=farm_ai_policies.revision+1,
                    platform_fallback_consent=excluded.platform_fallback_consent,consent_actor_id=excluded.consent_actor_id,
                    consent_at=excluded.consent_at,updated_by=excluded.updated_by,updated_at=clock_timestamp()
                """, farm, mode.name(), consent, consent, actor, consent, actor);
    }
    public void touchPolicy(UUID farm, UUID actor) {
        jdbc.update("""
                INSERT INTO farm_ai_policies(farm_id,mode,revision,updated_by) VALUES (?,'PLATFORM',1,?)
                ON CONFLICT(farm_id) DO UPDATE SET revision=farm_ai_policies.revision+1,updated_by=excluded.updated_by,updated_at=clock_timestamp()
                """, farm, actor);
    }
    private StoredCredential stored(ResultSet rs, int row) throws SQLException {
        byte[] bytes = rs.getBytes("encrypted_key");
        return new StoredCredential(rs.getObject("id", UUID.class), rs.getObject("farm_id", UUID.class), Provider.valueOf(rs.getString("provider")),
                rs.getLong("revision"), rs.getLong("storage_revision"), KeyStatus.valueOf(rs.getString("status")),
                bytes == null ? null : new EncryptedCredential(rs.getString("wrapping_key_id"), bytes), rs.getTimestamp("updated_at").toInstant());
    }
    public Optional<StoredCredential> key(UUID farm, Provider provider) {
        return jdbc.query("SELECT * FROM farm_ai_provider_keys WHERE farm_id=? AND provider=?", this::stored, farm, provider.name()).stream().findFirst();
    }
    public List<StoredCredential> keys(UUID farm) { return jdbc.query("SELECT * FROM farm_ai_provider_keys WHERE farm_id=? ORDER BY provider", this::stored, farm); }
    public void save(CredentialBinding binding, EncryptedCredential envelope, UUID actor) {
        jdbc.update("""
                INSERT INTO farm_ai_provider_keys(id,farm_id,provider,revision,status,wrapping_key_id,encrypted_key,updated_by)
                VALUES (?,?,?,?,'CONFIGURED',?,?,?)
                ON CONFLICT(farm_id,provider) DO UPDATE SET revision=excluded.revision,storage_revision=farm_ai_provider_keys.storage_revision+1,
                    status='CONFIGURED',wrapping_key_id=excluded.wrapping_key_id,encrypted_key=excluded.encrypted_key,
                    updated_by=excluded.updated_by,updated_at=clock_timestamp()
                """, binding.credentialId(), binding.farmId(), binding.provider().name(), binding.credentialRevision(), envelope.wrappingKeyId(), envelope.payload(), actor);
    }
    public void revoke(StoredCredential key, UUID actor) {
        int changed = jdbc.update("""
                UPDATE farm_ai_provider_keys SET status='REVOKED',revision=revision+1,storage_revision=storage_revision+1,
                    wrapping_key_id=NULL,encrypted_key=NULL,updated_by=?,updated_at=clock_timestamp() WHERE id=? AND revision=? AND status='CONFIGURED'
                """, actor, key.id(), key.revision());
        if (changed != 1) throw new AppException(ErrorCode.CONFLICT);
    }
    public void event(UUID farm, UUID actor, String operation, Provider provider, UUID credential, long revision) {
        jdbc.update("INSERT INTO farm_ai_settings_events(id,farm_id,actor_id,operation,provider,credential_id,revision) VALUES (?,?,?,?,?,?,?)",
                UUID.randomUUID(), farm, actor, operation, provider == null ? null : provider.name(), credential, revision);
    }
    public List<StoredCredential> rewrapCandidates(String active, int limit) {
        return jdbc.query("SELECT * FROM farm_ai_provider_keys WHERE status='CONFIGURED' AND wrapping_key_id<>? ORDER BY id LIMIT ?", this::stored, active, limit);
    }
    @Transactional
    public boolean rewrap(StoredCredential before, EncryptedCredential next) {
        int changed = jdbc.update("""
                UPDATE farm_ai_provider_keys SET wrapping_key_id=?,encrypted_key=?,storage_revision=storage_revision+1
                WHERE id=? AND farm_id=? AND provider=? AND revision=? AND storage_revision=? AND status='CONFIGURED'
                """, next.wrappingKeyId(), next.payload(), before.id(), before.farmId(), before.provider().name(), before.revision(), before.storageRevision());
        if (changed == 1) event(before.farmId(), null, "KEY_REWRAPPED", before.provider(), before.id(), before.revision());
        return changed == 1;
    }
}
