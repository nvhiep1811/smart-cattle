package com.smartcattle.core_service.domain.mcp.repository;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Context;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementUsageRepository;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Farm-first lock set matches worker/account command paths; every check uses a fresh SQL snapshot. */
@Repository @RequiredArgsConstructor
@ConditionalOnProperty(name = "app.mcp.enabled", havingValue = "true")
public class McpProposalAuthorizationRepository {
    private final JdbcTemplate jdbc;
    private final EntitlementUsageRepository usage;
    public void lock(Context context, UUID grant) {
        usage.lockWorkerFarms(context.actorId(), context.farmId());
        jdbc.query("SELECT id FROM users WHERE id=? FOR SHARE", (rs, n) -> rs.getObject(1, UUID.class), context.actorId());
        jdbc.query("SELECT id FROM farm_memberships WHERE farm_id=? AND user_id=? FOR SHARE",
                (rs, n) -> rs.getObject(1, UUID.class), context.farmId(), context.actorId());
        jdbc.query("SELECT id FROM mcp_grants WHERE id=? FOR SHARE", (rs, n) -> rs.getObject(1, UUID.class), grant);
    }
    public void require(Context context, UUID grant, long version, boolean owner) {
        Boolean current = jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM mcp_grants g JOIN users u ON u.id=g.user_id
                    JOIN farms f ON f.id=g.farm_id JOIN farm_memberships m ON m.farm_id=f.id AND m.user_id=u.id
                    WHERE g.id=? AND g.user_id=? AND g.farm_id=? AND g.client_id=?
                    AND g.user_token_version=? AND u.token_version=g.user_token_version
                    AND u.enabled AND u.email_verified AND f.status='ACTIVE' AND m.status='ACTIVE'
                    AND (m.required_after_authentication_generation IS NULL
                        OR g.authentication_generation>m.required_after_authentication_generation)
                    AND (?=false OR m.farm_role='FARM_OWNER') AND g.revoked_at IS NULL
                    AND g.created_at<=clock_timestamp() AND g.expires_at>clock_timestamp()
                    AND string_to_array(g.scopes,' ') @> ARRAY['mcp.propose']::text[])
                """, Boolean.class, grant, context.actorId(), context.farmId(), context.clientId(), version, owner);
        if (!Boolean.TRUE.equals(current)) throw new AppException(ErrorCode.FORBIDDEN);
    }
}
