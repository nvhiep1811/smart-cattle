package com.smartcattle.core_service.domain.operations.work;

import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.domain.notifications.WorkNotificationRepository;
import com.smartcattle.core_service.domain.cattle.service.CattleCommandGuard;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.operations.shared.OperationsRepository;
import com.smartcattle.core_service.domain.operations.work.MaterializeDtos.*;
import com.smartcattle.core_service.domain.operations.shared.OperationsChangePublisher;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.valid;
import static com.smartcattle.core_service.domain.operations.shared.OperationsRepository.Table.WORK_TASK;

@Service @RequiredArgsConstructor
public class MaterializeService {
    private final CattleCommandGuard guard;
    private final TenantContext tenant;
    private final MaterializeRepository repo;
    private final OperationsRepository operations;
    private final WorkNotificationRepository notifications;
    private final OperationsChangePublisher sync;

    @Transactional
    public MaterializeResponse materialize(UUID farm,String key,MaterializeRequest r) {
        return guard.execute(farm,false,"POST","/work-tasks/materialize",key,r,MaterializeResponse.class,()->{
            valid(r.from()!=null&&r.to()!=null,"from and to are required");
            long days=ChronoUnit.DAYS.between(r.from(),r.to());
            valid(days>=0&&days<31,"Window must contain 1..31 inclusive days");
            var sources=repo.sources(farm,tenant.getRole()==FarmRole.FARM_OWNER?null:tenant.getMembershipId(),r.from(),r.to());
            valid(sources.size()<=1000,"Window matches more than 1000 schedules");
            long occurrences=sources.stream().mapToLong(s->ChronoUnit.DAYS.between(s.first(),s.last())+1).sum();
            valid(occurrences<=10000,"Window matches more than 10000 occurrences");
            // Both limits are checked before the first task/audit mutation.
            UUID actor=guard.authorize(farm,false);int created=0;
            for(var source:sources) {
                for(var date=source.first();!date.isAfter(source.last());date=date.plusDays(1)) {
                    UUID task=repo.insertMissing(farm,source,date.atTime(source.time()),actor);
                    if(task!=null) {
                        created++;operations.audit(farm,actor,"CREATE",WORK_TASK,task,"Materialized source occurrence");
                        notifications.assigned(farm,task);sync.workTask(actor,operations.get(WORK_TASK,farm,task,WorkService.WorkTask.class));
                    }
                }
            }
            repo.auditCommand(farm,actor,sources.size(),(int)occurrences,created);
            return new MaterializeResponse(r.from(),r.to(),sources.size(),(int)occurrences,created);
        });
    }
}
