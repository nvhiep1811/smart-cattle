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
import java.util.ArrayList;
import java.util.List;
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
    private final WorkTimeService times;

    @Transactional
    public MaterializeResponse materialize(UUID farm,String key,MaterializeRequest r) {
        return guard.execute(farm,false,"POST","/work-tasks/materialize",key,r,MaterializeResponse.class,()->{
            valid(r.from()!=null&&r.to()!=null,"from and to are required");
            long days=ChronoUnit.DAYS.between(r.from(),r.to());
            valid(days>=0&&days<31,"Window must contain 1..31 inclusive days");
            UUID worker=tenant.getRole()==FarmRole.FARM_OWNER?null:tenant.getMembershipId();
            var sources=repo.sources(farm,worker,r.from(),r.to());
            valid(sources.size()<=1000,"Window matches more than 1000 schedules");
            long occurrences=sources.stream().mapToLong(s->ChronoUnit.DAYS.between(s.first(),s.last())+1).sum();
            valid(occurrences<=10000,"Window matches more than 10000 occurrences");
            // Both limits are checked before the first task/audit mutation.
            UUID actor=guard.authorize(farm,false);int created=0,issues=0,eligibleOccurrences=0;
            var diagnostics=new ArrayList<Diagnostic>();
            for(var source:sources) {
                for(var date=source.first();!date.isAfter(source.last());date=date.plusDays(1)) {
                    UUID assignee=repo.eligibleAssignee(farm,source,date);
                    if(assignee==null||(worker!=null&&!worker.equals(assignee)))continue;
                    eligibleOccurrences++;
                    UUID task=repo.insertMissing(farm,source,date.atTime(source.time()),actor);
                    if(task!=null) {
                        created++;times.initializeOccurrence(farm,task,actor);
                        operations.audit(farm,actor,"CREATE",WORK_TASK,task,"Materialized source occurrence");
                        notifications.assigned(farm,task);sync.workTask(actor,operations.get(WORK_TASK,farm,task,WorkService.WorkTask.class));
                    }
                    UUID existing=task==null?repo.existingTask(farm,source,date.atTime(source.time())):task;
                    if(existing!=null) {
                        var timing=times.reconcileOccurrence(farm,existing,actor);
                        if(timing.reason()!=null) {
                            issues++;if(diagnostics.size()<50)diagnostics.add(new Diagnostic(source.feed()?WorkTaskDtos.SourceType.FEEDING:WorkTaskDtos.SourceType.CARE,source.id(),operations.get(WORK_TASK,farm,existing,WorkService.WorkTask.class).scheduledAt(),timing.reason()));
                        }
                    }
                }
            }
            repo.auditCommand(farm,actor,sources.size(),eligibleOccurrences,created);
            return new MaterializeResponse(r.from(),r.to(),sources.size(),eligibleOccurrences,created,issues,issues>diagnostics.size(),List.copyOf(diagnostics));
        });
    }
}
