package com.smartcattle.core_service.domain.business_tool.repository;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent.Code;
import com.smartcattle.core_service.domain.notifications.api.NotificationResourceAuthority;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Authority facts only; no proposal execution, source payload, prices, URL or bearer capability is published. */
@Repository @RequiredArgsConstructor
public class DelegatedProposalNotificationRepository implements NotificationResourceAuthority {
    private final JdbcTemplate jdbc;
    private final DelegatedProposalRepository proposals;
    private final DelegatedProposalAuthorizationRepository rights;
    public record Recipient(UUID userId, UUID membershipId, String revision, UUID actor, Map<String, Object> params, Instant sourceExpiry) { }

    @Override public Set<Code> codes() {
        return Set.of(Code.DELEGATED_CREATED, Code.DELEGATED_WITHDRAWN, Code.DELEGATED_DECIDED, Code.DELEGATED_SUCCEEDED);
    }

    public List<Recipient> recipients(UUID farm, UUID proposal, Code code) {
        if (!codes().contains(code)) return List.of();
        String condition = switch (code) {
            case DELEGATED_CREATED -> """
                    m.farm_role='FARM_OWNER' AND b.decision IS NULL AND p.confirmation_status='PENDING'
                    AND p.execution_status='NOT_EXECUTED' AND p.expires_at>clock_timestamp()
                    """;
            case DELEGATED_WITHDRAWN -> "m.farm_role='FARM_OWNER' AND b.decision='WITHDRAW' AND p.confirmation_status='REJECTED'";
            case DELEGATED_DECIDED -> """
                    m.id=b.requester_membership_id AND m.user_id=b.requester_id AND m.farm_role='FIELD_WORKER'
                    AND ((b.decision='APPROVE' AND p.confirmation_status='CONFIRMED_PENDING_EXECUTION')
                        OR (b.decision='REJECT' AND p.confirmation_status='REJECTED'))
                    """;
            case DELEGATED_SUCCEEDED -> """
                    m.id=b.requester_membership_id AND m.user_id=b.requester_id AND m.farm_role='FIELD_WORKER'
                    AND b.decision='APPROVE' AND p.confirmation_status='CONFIRMED_PENDING_EXECUTION' AND p.execution_status='SUCCEEDED'
                    """;
            default -> throw new IllegalArgumentException("Unsupported delegation event");
        };
        return jdbc.query("""
                SELECT m.user_id,m.id,b.requester_id,b.decision,b.decision_actor_id,p.expires_at,
                    coalesce(requester.required_after_authentication_generation,0) AS requester_cutoff
                FROM agent_action_proposals p JOIN business_proposal_delegations b
                    ON b.proposal_id=p.id AND b.farm_id=p.farm_id AND b.requester_id=p.created_by
                JOIN farms f ON f.id=p.farm_id AND f.status='ACTIVE'
                JOIN farm_memberships requester ON requester.id=b.requester_membership_id
                    AND requester.farm_id=b.farm_id AND requester.user_id=b.requester_id AND requester.status='ACTIVE'
                    AND requester.farm_role='FIELD_WORKER' AND requester.version=b.requester_membership_version
                JOIN users source ON source.id=b.requester_id AND source.enabled AND source.email_verified
                    AND source.platform_role IS NULL AND source.token_version=b.requester_token_version
                JOIN farm_memberships m ON m.farm_id=p.farm_id AND m.status='ACTIVE'
                JOIN users u ON u.id=m.user_id AND u.enabled AND u.email_verified AND u.platform_role IS NULL
                WHERE p.farm_id=? AND p.id=? AND p.approval_mode='OWNER' AND %s
                """.formatted(condition), (row, index) -> {
                    String revision = switch (code) {
                        case DELEGATED_CREATED -> "CREATED";
                        case DELEGATED_WITHDRAWN -> "WITHDRAW";
                        case DELEGATED_DECIDED -> row.getString("decision");
                        case DELEGATED_SUCCEEDED -> "SUCCEEDED";
                        default -> throw new IllegalArgumentException();
                    };
                    var params = new LinkedHashMap<String, Object>(); params.put("requesterCutoff", Long.toString(row.getLong("requester_cutoff")));
                    if (code == Code.DELEGATED_DECIDED || code == Code.DELEGATED_SUCCEEDED) params.put("decision", revision);
                    return new Recipient(row.getObject("user_id", UUID.class), row.getObject("id", UUID.class), revision,
                            row.getObject(code == Code.DELEGATED_CREATED ? "requester_id" : "decision_actor_id", UUID.class),
                            Map.copyOf(params), row.getTimestamp("expires_at").toInstant());
                }, farm, proposal);
    }

    @Override public boolean isCurrent(NotificationEvent event) {
        boolean bound = recipients(event.farmId(), event.resourceId(), event.code()).stream().anyMatch(r ->
                r.userId().equals(event.recipientUserId()) && r.membershipId().equals(event.recipientMembershipId())
                        && r.revision().equals(event.revision()) && r.actor().equals(event.actorUserId()) && r.params().equals(event.params()));
        if (!bound) return false;
        try {
            var stored = proposals.find(event.farmId(), event.resourceId(), false);
            rights.requireCurrent(stored.requester());
            rights.requireScope(stored.requester(), stored.proposal().proposedChanges());
            return true;
        } catch (AppException unavailable) {
            if (Set.of(ErrorCode.FORBIDDEN, ErrorCode.UNAUTHORIZED, ErrorCode.RESOURCE_NOT_FOUND).contains(unavailable.getErrorCode())) return false;
            throw unavailable;
        }
    }
}
