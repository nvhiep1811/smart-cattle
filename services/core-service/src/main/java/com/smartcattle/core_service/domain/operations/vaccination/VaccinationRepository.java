package com.smartcattle.core_service.domain.operations.vaccination;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.operations.health.HealthRepository;
import com.smartcattle.core_service.domain.operations.shared.OperationsRepository;
import com.smartcattle.core_service.domain.operations.shared.OperationsPolicy;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.*;
import static com.smartcattle.core_service.domain.operations.shared.OperationsRepository.Table.*;
import static com.smartcattle.core_service.domain.operations.shared.OperationsRepository.values;

@Repository @RequiredArgsConstructor
public class VaccinationRepository {
    private final JdbcTemplate jdbc;
    private final OperationsRepository repo;
    private final OperationsPolicy policy;
    private final HealthRepository health;

    public List<UUID> resolve(UUID farm,TargetScope scope,UUID barn,List<UUID> ids) {
        valid(scope!=null,"targetScope is required");
        valid((scope==TargetScope.BARN)==(barn!=null),"barnId is required only for BARN");
        valid(scope==TargetScope.CATTLE ? ids!=null&&!ids.isEmpty() : ids==null,"cattleIds are required only for CATTLE");
        List<UUID> resolved;
        if(scope==TargetScope.CATTLE) {
            var cattleIds = Objects.requireNonNull(ids);
            valid(cattleIds.size()<=500&&new HashSet<>(cattleIds).size()==cattleIds.size()&&!cattleIds.contains(null),"Provide 1..500 distinct cattleIds");
            for(UUID id:cattleIds)health.activeCattle(farm,id);
            resolved=List.copyOf(cattleIds);
        } else {
            if(barn!=null)policy.scope(farm,barn,null,true);
            resolved=jdbc.query("select id from cattle where farm_id=? and status='ACTIVE' and deleted_at is null"+
                    (barn==null?"":" and barn_id=?")+" order by id",(r,n)->r.getObject(1,UUID.class),barn==null?new Object[]{farm}:new Object[]{farm,barn});
        }
        available(!resolved.isEmpty(),"Vaccination target set must not be empty");return resolved;
    }
    public List<UUID> selected(UUID farm,UUID schedule) {
        return jdbc.query("select cattle_id from vaccination_targets where farm_id=? and schedule_id=? and selected=true order by id",
                (r,n)->r.getObject(1,UUID.class),farm,schedule);
    }
    public PageResponse<VaccinationTarget> targets(UUID farm,UUID schedule,int page,int size) {
        PageResponse.validate(page,size);
        long count=jdbc.queryForObject("select count(*) from vaccination_targets where farm_id=? and schedule_id=?",Long.class,farm,schedule);
        var rows=jdbc.query("select id from vaccination_targets where farm_id=? and schedule_id=? order by created_at,id limit ? offset ?",
                (r,n)->r.getObject(1,UUID.class),farm,schedule,size,(long)page*size);
        return PageResponse.of(rows.stream().map(id->repo.get(VACCINATION_TARGET,farm,id,VaccinationTarget.class)).toList(),page,size,count);
    }
    public boolean hasResults(UUID farm,UUID schedule) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from vaccination_records where farm_id=? and schedule_id=?)",Boolean.class,farm,schedule));
    }
    /** Farm lock and transaction are held by the command service. Never rewrite completed rows. */
    public List<UUID> refresh(UUID farm,UUID schedule,List<UUID> desired,String reason,UUID actor) {
        List<UUID> changed=new ArrayList<>();
        var rows=jdbc.query("select id from vaccination_targets where farm_id=? and schedule_id=? order by id",
                (r,n)->repo.get(VACCINATION_TARGET,farm,r.getObject(1,UUID.class),VaccinationTarget.class),farm,schedule);
        Set<UUID> remaining=new LinkedHashSet<>(desired);
        for(var row:rows) {
            boolean retain=remaining.remove(row.cattleId());
            if(row.status()==TargetStatus.COMPLETED)continue;
            if(!retain&&row.selected()) {
                valid(reason!=null&&!reason.isBlank(),"removalReason is required for removed targets");
                String removalReason = Objects.requireNonNull(reason).trim();
                repo.update(VACCINATION_TARGET,farm,row.id(),values("selected",false,"status","SKIPPED","reason",removalReason,"updated_at",Timestamp.from(Instant.now())));
                repo.audit(farm,actor,"TARGET_REMOVED",VACCINATION_TARGET,row.id(),removalReason);
                changed.add(row.id());
            } else if(retain&&!row.selected()) {
                // Reselection does not silently undo a skip; explicit target PENDING is required.
                repo.update(VACCINATION_TARGET,farm,row.id(),values("selected",true,"updated_at",Timestamp.from(Instant.now())));
                repo.audit(farm,actor,"TARGET_RESELECTED",VACCINATION_TARGET,row.id(),null);
                changed.add(row.id());
            }
        }
        for(UUID cattle:remaining) {
            UUID id=UUID.randomUUID();repo.insert(VACCINATION_TARGET,values("id",id,"farm_id",farm,"schedule_id",schedule,"cattle_id",cattle,"status","PENDING"));
            repo.audit(farm,actor,"CREATE",VACCINATION_TARGET,id,"Schedule snapshot");
            changed.add(id);
        }
        return changed;
    }
    public ScheduleStatus aggregate(UUID farm,UUID schedule) {
        long pending=jdbc.queryForObject("select count(*) from vaccination_targets where farm_id=? and schedule_id=? and status not in ('COMPLETED','SKIPPED')",Long.class,farm,schedule);
        return pending==0?ScheduleStatus.COMPLETED:hasResults(farm,schedule)?ScheduleStatus.IN_PROGRESS:ScheduleStatus.PLANNED;
    }
}
