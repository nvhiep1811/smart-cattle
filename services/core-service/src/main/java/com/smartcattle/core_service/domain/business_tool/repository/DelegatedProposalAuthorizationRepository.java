package com.smartcattle.core_service.domain.business_tool.repository;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionCommand;
import com.smartcattle.core_service.config.properties.DelegatedProposalProperties;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.Origin;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.OwnerSnapshot;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.RequesterSnapshot;
import com.smartcattle.core_service.domain.operations.work.WorkTimeRepository;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.SourceRef;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.SourceType;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Repository;

/** Fresh SQL authority and object scope checks; never an API or an alternative domain executor. */
@Repository @RequiredArgsConstructor
public class DelegatedProposalAuthorizationRepository {
    private final JdbcTemplate jdbc;
    private final WorkTimeRepository times;
    private final DelegatedProposalProperties properties;

    public record Member(UUID id, UUID userId, long membershipVersion, long tokenVersion, String role) { }

    public Member member(UUID farm, UUID user) {
        return jdbc.query("""
                SELECT m.id,m.user_id,m.version,u.token_version,m.farm_role FROM farm_memberships m
                JOIN users u ON u.id=m.user_id JOIN farms f ON f.id=m.farm_id
                WHERE m.farm_id=? AND m.user_id=? AND m.status='ACTIVE' AND f.status='ACTIVE'
                    AND u.enabled AND u.email_verified AND u.platform_role IS NULL
                """, (row, n) -> new Member(row.getObject(1, UUID.class), row.getObject(2, UUID.class),
                        row.getLong(3), row.getLong(4), row.getString(5)), farm, user).stream().findFirst()
                .orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN));
    }

    public void requireCurrent(RequesterSnapshot requester) {
        if (requester == null) throw new AppException(ErrorCode.FORBIDDEN);
        Member member = member(requester.farmId(), requester.userId());
        if (!"FIELD_WORKER".equals(member.role()) || !member.id().equals(requester.membershipId())
                || member.membershipVersion() != requester.membershipVersion() || member.tokenVersion() != requester.tokenVersion())
            throw new AppException(ErrorCode.FORBIDDEN);
        boolean source;
        if (requester.origin() == Origin.INTERNAL_AGENT) {
            source = Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS(SELECT 1 FROM agent_conversations WHERE id=? AND farm_id=? AND created_by=?)
                    """, Boolean.class, requester.conversationId(), requester.farmId(), requester.userId()));
        } else {
            source = Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS(SELECT 1 FROM mcp_grants WHERE id=? AND farm_id=? AND user_id=? AND client_id=?
                        AND user_token_version=? AND revoked_at IS NULL AND created_at<=clock_timestamp()
                        AND expires_at>clock_timestamp() AND string_to_array(scopes,' ') @> ARRAY['mcp.propose']::text[])
                    """, Boolean.class, requester.grantId(), requester.farmId(), requester.userId(), requester.clientId(), requester.tokenVersion()));
        }
        if (!source) throw new AppException(ErrorCode.FORBIDDEN);
    }

    public void requireOwner(UUID farm, OwnerSnapshot owner) {
        Member member = member(farm, owner.userId());
        if (!"FARM_OWNER".equals(member.role()) || !member.id().equals(owner.membershipId())
                || member.membershipVersion() != owner.membershipVersion() || member.tokenVersion() != owner.tokenVersion())
            throw new AppException(ErrorCode.FORBIDDEN);
    }

    /** One sorted union, not two independently acquired actor lock sets. Caller owns the transaction. */
    public List<UUID> lock(RequesterSnapshot requester, UUID ownerId) {
        try { return acquire(requester, ownerId); }
        catch (DataAccessException failure) { throw DelegatedProposalLockFailures.translate(failure); }
    }
    private List<UUID> acquire(RequesterSnapshot requester, UUID ownerId) {
        jdbc.queryForObject("SELECT set_config('lock_timeout',?,true)", String.class, properties.lockTimeout().toMillis() + "ms");
        List<UUID> farms = jdbc.query("""
                SELECT f.id FROM farms f WHERE f.id=? OR EXISTS(SELECT 1 FROM farm_memberships m
                    WHERE m.farm_id=f.id AND m.user_id IN (?,?::uuid) AND m.farm_role='FIELD_WORKER')
                ORDER BY f.id FOR UPDATE OF f
                """, (row, n) -> row.getObject(1, UUID.class), requester.farmId(), requester.userId(), ownerId);
        jdbc.query("SELECT id FROM users WHERE id IN (?,?::uuid) ORDER BY id FOR SHARE",
                (row, n) -> row.getObject(1, UUID.class), requester.userId(), ownerId);
        jdbc.query("SELECT id FROM farm_memberships WHERE farm_id=? AND user_id IN (?,?::uuid) ORDER BY id FOR SHARE",
                (row, n) -> row.getObject(1, UUID.class), requester.farmId(), requester.userId(), ownerId);
        if (requester.origin() == Origin.MCP)
            jdbc.query("SELECT id FROM mcp_grants WHERE id=? FOR SHARE", (row, n) -> row.getObject(1, UUID.class), requester.grantId());
        return farms;
    }

    public void requireScope(RequesterSnapshot requester, BusinessActionCommand command) {
        requireCurrent(requester);
        UUID farm = requester.farmId();
        switch (command) {
            case BusinessActionCommand.GrowthRecord ignored -> throw new AppException(ErrorCode.FORBIDDEN);
            case BusinessActionCommand.CattleMovement ignored -> throw new AppException(ErrorCode.FORBIDDEN);
            case BusinessActionCommand.CareSchedule c -> {
                assignee(requester, c.payload().assignedMembershipId(), false);
                careTarget(farm, c.payload().barnId(), c.payload().cattleId());
            }
            case BusinessActionCommand.FeedingSchedule c -> {
                assignee(requester, c.payload().assignedMembershipId(), false);
                feedTarget(farm, c.payload().barnId(), c.payload().productionBatchId());
                visible(farm, Resource.FEED, c.payload().feedTypeId());
            }
            case BusinessActionCommand.VaccinationSchedule c -> {
                assignee(requester, c.payload().assignedMembershipId(), false);
                if (c.payload().cattleIds() == null || c.payload().cattleIds().isEmpty() || c.payload().cattleIds().size() > 20) throw invalid();
                c.payload().cattleIds().forEach(id -> visible(farm, Resource.CATTLE, id));
            }
            case BusinessActionCommand.WorkTask c -> assignee(requester, c.payload().assignedMembershipId(), true);
            case BusinessActionCommand.SalePlan c -> {
                if (c.payload().items() == null || c.payload().items().isEmpty() || c.payload().items().size() > 20) throw invalid();
                c.payload().items().forEach(item -> visible(farm, Resource.CATTLE, item.cattleId()));
            }
            case BusinessActionCommand.CareRecord c -> {
                careTarget(farm, c.payload().barnId(), c.payload().cattleId());
                if (c.payload().scheduleId() != null) assigned(requester, Resource.CARE_SCHEDULE, c.payload().scheduleId());
            }
            case BusinessActionCommand.FeedingLog c -> {
                feedTarget(farm, c.payload().barnId(), c.payload().productionBatchId());
                visible(farm, Resource.FEED, c.payload().feedTypeId());
                if (c.payload().scheduleId() != null) {
                    UUID member = scheduleMember(farm, Resource.FEED_SCHEDULE, c.payload().scheduleId());
                    if (c.payload().occurrenceAt() == null) throw invalid();
                    var approved = times.planForOccurrence(farm, new SourceRef(SourceType.FEEDING, c.payload().scheduleId()),
                            c.payload().occurrenceAt().toLocalDate());
                    if (approved.isPresent()) member = approved.get().assignedMembershipId();
                    if (!requester.membershipId().equals(member)) throw hidden();
                }
            }
            case BusinessActionCommand.VaccinationRecord c -> {
                visible(farm, Resource.CATTLE, c.payload().cattleId());
                if ((c.payload().scheduleId() == null) != (c.payload().targetId() == null)) throw invalid();
                if (c.payload().scheduleId() != null) {
                    assigned(requester, Resource.VACCINATION_SCHEDULE, c.payload().scheduleId());
                    if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                            SELECT EXISTS(SELECT 1 FROM vaccination_targets WHERE id=? AND farm_id=? AND schedule_id=? AND cattle_id=?)
                            """, Boolean.class, c.payload().targetId(), farm, c.payload().scheduleId(), c.payload().cattleId()))) throw hidden();
                }
            }
        }
    }

    private void assignee(RequesterSnapshot requester, UUID assignee, boolean required) {
        if (required && assignee == null) throw invalid();
        if (assignee != null && !assignee.equals(requester.membershipId())) throw new AppException(ErrorCode.FORBIDDEN);
    }
    private void careTarget(UUID farm, UUID barn, UUID cattle) {
        if ((barn == null) == (cattle == null)) throw invalid();
        visible(farm, barn == null ? Resource.CATTLE : Resource.BARN, barn == null ? cattle : barn);
    }
    private void feedTarget(UUID farm, UUID barn, UUID batch) {
        if ((barn == null) == (batch == null)) throw invalid();
        visible(farm, barn == null ? Resource.BATCH : Resource.BARN, barn == null ? batch : barn);
    }
    private enum Resource {
        BARN("barns"), CATTLE("cattle"), BATCH("production_batches"), FEED("feed_types"),
        CARE_SCHEDULE("care_schedules"), FEED_SCHEDULE("feeding_schedules"), VACCINATION_SCHEDULE("vaccination_schedules");
        final String table;
        Resource(String table) { this.table = table; }
    }
    private void visible(UUID farm, Resource resource, UUID id) {
        if (id == null) throw invalid();
        String deleted = resource == Resource.CATTLE ? " AND deleted_at IS NULL" : "";
        if (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM " + resource.table + " WHERE farm_id=? AND id=?" + deleted + ")",
                Boolean.class, farm, id))) throw hidden();
    }
    private void assigned(RequesterSnapshot requester, Resource resource, UUID schedule) {
        if (!Objects.equals(requester.membershipId(), scheduleMember(requester.farmId(), resource, schedule))) throw hidden();
    }
    private UUID scheduleMember(UUID farm, Resource resource, UUID schedule) {
        var members = jdbc.query("SELECT assigned_membership_id FROM " + resource.table + " WHERE farm_id=? AND id=?",
                (row, n) -> row.getObject(1, UUID.class), farm, schedule);
        if (members.isEmpty()) throw hidden();
        return members.getFirst();
    }
    private AppException invalid() { return new AppException(ErrorCode.INVALID_INPUT); }
    private AppException hidden() { return new AppException(ErrorCode.RESOURCE_NOT_FOUND); }
}
