package com.smartcattle.core_service.common.command;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.*;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.farm.spi.FarmSubscriptionAccess;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import java.security.*;
import java.util.*;
import java.util.function.Supplier;
import com.fasterxml.jackson.core.JsonProcessingException;

/** Must run inside the caller's transaction. Farm lock serializes catalog capacity and cattle commands.
 * Lock order: authorize, farm, authorize again, receipt, domain rows. No network calls in the transaction.
 */
@Component("cattleCommandGuard")
@RequiredArgsConstructor
public class FarmCommandGuard {
    private final TenantAccessPolicy access;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final FarmSubscriptionAccess lifecycle;
    public UUID authorize(UUID farm,boolean owner) {
        if(farm==null) throw new AppException(ErrorCode.INVALID_INPUT,"X-Farm-Id is required");
        return access.require(farm,owner).getUser().getId();
    }
    public UUID lock(UUID farm,boolean owner) {
        UUID user=authorize(farm,owner);
        jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE",UUID.class,farm);
        // SQL snapshot is refreshed after waiting for the lock; do not rely on a cached JPA membership.
        Boolean allowed=jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM farm_memberships m JOIN farms f ON f.id=m.farm_id JOIN users u ON u.id=m.user_id
                WHERE m.farm_id=? AND m.user_id=? AND m.status='ACTIVE' AND f.status='ACTIVE' AND u.enabled=true
                AND (?=false OR m.farm_role='FARM_OWNER'))
                """,Boolean.class,farm,user,owner);
        if(!Boolean.TRUE.equals(allowed)) throw new AppException(ErrorCode.FORBIDDEN);
        // Recheck the pinned login origin, and do not return stale pre-wait JPA role/context.
        access.requireCurrent(farm,owner);
        return user;
    }
    public <T> T execute(UUID farm,boolean owner,String method,String route,String key,Object request,Class<T> type,Supplier<T> action) {
        return execute(farm,owner,method,route,key,request,type,CommandReplayPolicy.ALLOW_DOMAIN_RECOVERY,action);
    }
    public <T> T execute(UUID farm,boolean owner,String method,String route,String key,Object request,Class<T> type,
                         CommandReplayPolicy replayPolicy,Supplier<T> action) {
        return executeAuthorized(farm,owner,method,route,key,request,type,replayPolicy,true,action);
    }
    /** Only fixed, server-owned support creation routes. Never expose an admission flag to a REST/Sync/tool request. */
    public <T> T executeSupport(UUID farm,String route,String key,Object request,Class<T> type,Supplier<T> action) {
        if(!Set.of("/support-conversations","/support-tickets").contains(route)) throw new AppException(ErrorCode.INVALID_INPUT);
        return executeAuthorized(farm,false,"POST",route,key,request,type,CommandReplayPolicy.ALLOW_DOMAIN_RECOVERY,false,action);
    }
    private <T> T executeAuthorized(UUID farm,boolean owner,String method,String route,String key,Object request,Class<T> type,
                                   CommandReplayPolicy replayPolicy,boolean businessWrite,Supplier<T> action) {
        Objects.requireNonNull(replayPolicy,"Command replay policy is required");
        UUID user=lock(farm,owner);
        if(key==null || key.isBlank() || key.length()>128) throw new AppException(ErrorCode.INVALID_INPUT,"Idempotency-Key (1..128 characters) is required");
        try {
            String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(request)));
            var stored=jdbc.query("""
                    SELECT request_hash,response::text,
                        response_redacted_at IS NOT NULL OR created_at <= CURRENT_TIMESTAMP-INTERVAL '90 days' AS expired
                    FROM cattle_command_receipts WHERE farm_id=? AND user_id=? AND method=? AND route=? AND command_key=?
                    """, (r,n)->new Receipt(r.getString(1),r.getString(2),r.getBoolean(3)),farm,user,method,route,key);
            boolean existingReceipt=!stored.isEmpty();
            if(!stored.isEmpty()) {
                Receipt receipt=stored.getFirst();
                if(!receipt.hash().equals(hash)) throw new AppException(ErrorCode.CONFLICT,"Idempotency key was used with a different request");
                if(receipt.expired() || (receipt.response()==null
                        && replayPolicy==CommandReplayPolicy.REQUIRE_STORED_RESPONSE)) {
                    throw new AppException(ErrorCode.IDEMPOTENCY_REPLAY_EXPIRED);
                }
                if(receipt.response()!=null)return json.readValue(receipt.response(),type);
            }
            // Stored responses remain replayable after expiry; an absent response is not permission for a new write.
            if(businessWrite) lifecycle.requireWriteAdmission(farm);
            T result=action.get();
            String response=json.writeValueAsString(result);
            if(existingReceipt) {
                jdbc.update("UPDATE cattle_command_receipts SET response=?::jsonb WHERE farm_id=? AND user_id=? AND method=? AND route=? AND command_key=?",
                        response,farm,user,method,route,key);
            } else {
                jdbc.update("INSERT INTO cattle_command_receipts(farm_id,user_id,method,route,command_key,request_hash,response) VALUES (?,?,?,?,?,?,?::jsonb)",
                        farm,user,method,route,key,hash,response);
            }
            return result;
        } catch(JsonProcessingException | NoSuchAlgorithmException e) {
            throw new IllegalStateException("Cannot encode command receipt",e);
        }
    }
    private record Receipt(String hash, String response, boolean expired) {}
}
