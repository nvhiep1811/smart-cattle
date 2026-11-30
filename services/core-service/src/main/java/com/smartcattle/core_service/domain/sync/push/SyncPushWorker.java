package com.smartcattle.core_service.domain.sync.push;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.GrowthRequest;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.cattle.service.CattleService;
import com.smartcattle.core_service.domain.operations.care.CareDtos;
import com.smartcattle.core_service.domain.operations.care.CareService;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos;
import com.smartcattle.core_service.domain.operations.feed.FeedService;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationService;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.CompleteRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.ProgressRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.VersionRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTaskLifecycleService;
import com.smartcattle.core_service.domain.sync.push.SyncPushDtos.Prepared;
import com.smartcattle.core_service.domain.sync.push.SyncPushDtos.Result;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Each proxy invocation commits its domain write and receipt before the caller returns APPLIED. */
@Service
@RequiredArgsConstructor
public class SyncPushWorker {
    private final FarmCommandGuard guard;
    private final JdbcTemplate jdbc;
    private final CattleService cattle;
    private final FeedService feed;
    private final CareService care;
    private final VaccinationService vaccination;
    private final WorkTaskLifecycleService workTasks;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public UUID check(UUID farm, UUID device) {
        UUID user = guard.lock(farm, false);
        boolean allowed = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM sync_devices d
                    JOIN farm_memberships m ON m.id=d.farm_membership_id
                    JOIN users u ON u.id=d.user_id
                    WHERE d.id=? AND d.user_id=? AND m.user_id=d.user_id AND m.farm_id=?
                    AND d.status='ACTIVE' AND m.status='ACTIVE' AND u.enabled=TRUE
                    AND u.platform_role IS NULL AND m.farm_role IN ('FARM_OWNER','FIELD_WORKER'))
                """, Boolean.class, device, user, farm));
        if (!allowed) throw new AppException(ErrorCode.FORBIDDEN);
        return user;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Result apply(UUID farm, UUID device, Prepared command) {
        // Internal check intentionally joins this transaction; farm lock is held through commit.
        UUID user = check(farm, device);
        // Bàn giao lô #31: work handed away while the phone was offline comes back to whoever opens it first.
        if (command.type() == SyncPushDtos.Type.WORK_TASK_START) workTasks.takeBackIfHandedOver(farm, command.entityId());
        if (command.type() == SyncPushDtos.Type.WORK_TASK_START
                || command.type() == SyncPushDtos.Type.WORK_TASK_PROGRESS
                || command.type() == SyncPushDtos.Type.WORK_TASK_COMPLETE) {
            workTasks.requireCurrentTaskAccess(farm, command.entityId());
        }
        var existing = jdbc.query("""
                SELECT request_hash,resource_id FROM sync_push_receipts
                WHERE device_id=? AND operation_id=? AND farm_id=? AND user_id=?
                """, (r, n) -> new Receipt(r.getString(1), r.getObject(2, UUID.class)),
                device, command.operationId(), farm, user);
        if (!existing.isEmpty()) {
            var receipt = existing.getFirst();
            if (!receipt.hash().equals(command.hash())) throw new AppException(ErrorCode.CONFLICT);
            return new Result(command.operationId(), "REPLAYED", receipt.id(), "SUCCESS", "Previously applied");
        }
        String key = "sync:" + device + ":" + command.operationId();
        UUID id = switch (command.type()) {
            case GROWTH_RECORD_CREATE -> cattle.addGrowth(farm, command.entityId(), key, (GrowthRequest) command.payload()).id();
            case FEED_LOG_CREATE -> feed.createLog(farm, key, (FeedDtos.LogRequest) command.payload()).id();
            case CARE_RECORD_CREATE -> care.createRecord(farm, key, (CareDtos.RecordRequest) command.payload()).id();
            case VACCINATION_RECORD_CREATE -> vaccination.createRecord(farm, key, (VaccinationDtos.RecordRequest) command.payload()).id();
            case WORK_TASK_START -> workTasks.start(farm, command.entityId(), key, (VersionRequest) command.payload()).id();
            case WORK_TASK_PROGRESS -> workTasks.progress(farm, command.entityId(), key, (ProgressRequest) command.payload()).id();
            case WORK_TASK_COMPLETE -> workTasks.complete(farm, command.entityId(), key, (CompleteRequest) command.payload()).id();
        };
        jdbc.update("""
                INSERT INTO sync_push_receipts(device_id,operation_id,farm_id,user_id,request_hash,resource_id)
                VALUES (?,?,?,?,?,?)
                """, device, command.operationId(), farm, user, command.hash(), id);
        return new Result(command.operationId(), "APPLIED", id, "SUCCESS", "Applied");
    }
    private record Receipt(String hash, UUID id) { }
}
