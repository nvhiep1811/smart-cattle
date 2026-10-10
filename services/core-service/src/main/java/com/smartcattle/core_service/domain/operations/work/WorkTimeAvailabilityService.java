package com.smartcattle.core_service.domain.operations.work;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.cattle.service.CattleCommandGuard;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import com.smartcattle.core_service.domain.operations.shared.OperationsRepository;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.AvailabilityQuery;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.AvailabilityState;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.BusyWindow;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.MemberAvailability;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Plan;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.SlotState;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.SourceRef;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Window;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.valid;

/** An advisory snapshot, never a reservation. Commands recheck under the farm lock. */
@Service
@RequiredArgsConstructor
public class WorkTimeAvailabilityService {
    private final CattleCommandGuard guard;
    private final JdbcTemplate jdbc;
    private final OperationsRepository operations;
    private final WorkTimeRepository times;
    private final WorkTimeService policy;

    @Transactional(readOnly=true)
    public PageResponse<MemberAvailability> availability(UUID farm,AvailabilityQuery query) {
        guard.authorize(farm,true);
        valid(query!=null,"Availability query is required");
        Window requested=new Window(query.startsAt(),query.endsAt());
        valid(query.searchUntil()!=null && !query.searchUntil().isBefore(query.endsAt())
                && !query.searchUntil().isAfter(query.startsAt().plusDays(31)) && query.searchUntil().getNano()%1000==0,
                "searchUntil must contain the full interval and be within 31 days");
        valid(query.page()>=0 && query.size()>=1 && query.size()<=100,"Availability page/size is invalid");
        valid((query.editingSourceType()==null)==(query.editingSourceId()==null),"Editing source requires both type and ID");
        SourceRef editing=query.editingSourceType()==null?null:new SourceRef(query.editingSourceType(),query.editingSourceId());
        Plan editedPlan=null;
        if(editing!=null) {
            var table=switch(editing.type()) {case STANDALONE->OperationsRepository.Table.WORK_TASK;case FEEDING->OperationsRepository.Table.FEED_SCHEDULE;case CARE->OperationsRepository.Table.CARE_SCHEDULE;case VACCINATION->OperationsRepository.Table.VACCINATION_SCHEDULE;};
            operations.get(table,farm,editing.id(),Map.class);
            editedPlan=times.planForSource(farm,editing).orElse(null);
        }
        String filter=query.membershipId()==null?"":" and m.id=?";
        var args=new ArrayList<Object>(List.of(farm));if(query.membershipId()!=null)args.add(query.membershipId());
        String members=" from farm_memberships m join users u on u.id=m.user_id and u.enabled=true where m.farm_id=? and m.status='ACTIVE'"+filter;
        long total=jdbc.queryForObject("select count(*)"+members,Long.class,args.toArray());
        if(query.membershipId()!=null && total==0)throw new OperationsNotFoundException();
        args.add(query.size());args.add((long)query.page()*query.size());
        var rows=jdbc.query("select m.id,coalesce(m.farm_display_name,u.display_name,u.username) full_name"+members+" order by m.id limit ? offset ?",
                (row,index)->new Member(row.getObject("id",UUID.class),row.getString("full_name")),args.toArray());
        var items=new ArrayList<MemberAvailability>();
        for(var member:rows)items.add(evaluate(farm,member,query,requested,editing,editedPlan));
        return PageResponse.of(List.copyOf(items),query.page(),query.size(),total);
    }

    private record Member(UUID id,String name) { }
    private record Reservation(UUID owner,Window window) { }

    private MemberAvailability evaluate(UUID farm,Member member,AvailabilityQuery query,Window requested,SourceRef editing,Plan editedPlan) {
        var unknown=policy.unknownSources(farm,member.id(),query.startsAt().toLocalDate(),query.searchUntil().toLocalDate()).stream()
                .filter(source->!source.equals(editing)).toList();
        var slots=times.slotsForPeriod(farm,member.id(),query.startsAt(),query.searchUntil());
        Set<Reservation> released=slots.stream().filter(slot->slot.state()==SlotState.RELEASED)
                .map(slot->new Reservation(slot.roundId()==null?slot.planId():slot.roundId(),slot.window())).collect(Collectors.toSet());
        Map<Reservation,BusyWindow> busy=new LinkedHashMap<>();
        for(Plan plan:times.activePlansForMember(farm,member.id(),query.startsAt().toLocalDate(),query.searchUntil().toLocalDate())) {
            if(plan.source().equals(editing))continue;
            if(plan.standaloneWindow()!=null) add(busy,plan,plan.standaloneWindow(),query,released);
            else if(plan.rule()!=null) {
                LocalDate first=query.startsAt().toLocalDate().minusDays(1);
                if(first.isBefore(plan.effectiveFrom()))first=plan.effectiveFrom();
                if(first.isBefore(plan.rule().firstDate()))first=plan.rule().firstDate();
                LocalDate last=query.searchUntil().toLocalDate();
                if(plan.rule().lastDate()!=null && last.isAfter(plan.rule().lastDate()))last=plan.rule().lastDate();
                for(LocalDate day=first;!day.isAfter(last);day=day.plusDays(1))add(busy,plan,plan.rule().occurrence(day),query,released);
            }
        }
        for(var slot:slots) {
            if(slot.state()!=SlotState.RESERVED || (editedPlan!=null && Objects.equals(slot.planId(),editedPlan.id())))continue;
            var key=new Reservation(slot.roundId()==null?slot.planId():slot.roundId(),slot.window());
            busy.putIfAbsent(key,new BusyWindow(null,slot.roundId(),slot.window()));
        }
        var all=busy.values().stream().sorted(Comparator.comparing(b->b.window().startsAt())).toList();
        boolean verified=unknown.isEmpty();
        boolean conflict=all.stream().anyMatch(b->WorkTimeRules.overlaps(requested,b.window()));
        var next=verified?WorkTimeRules.firstFree(requested,query.searchUntil(),all.stream().map(BusyWindow::window).toList()).map(Window::startsAt).orElse(null):null;
        return new MemberAvailability(member.id(),member.name(),!verified?AvailabilityState.UNVERIFIED:conflict?AvailabilityState.CONFLICT:AvailabilityState.AVAILABLE,
                verified,all.stream().limit(50).toList(),all.size(),all.size()>50,unknown.stream().limit(50).toList(),unknown.size(),unknown.size()>50,next);
    }
    private void add(Map<Reservation,BusyWindow> busy,Plan plan,Window window,AvailabilityQuery query,Set<Reservation> released) {
        if(!window.startsAt().isBefore(query.searchUntil()) || !window.endsAt().isAfter(query.startsAt()))return;
        var key=new Reservation(plan.executionRoundId()==null?plan.id():plan.executionRoundId(),window);
        if(!released.contains(key))busy.putIfAbsent(key,new BusyWindow(plan.source(),plan.executionRoundId(),window));
    }
}
