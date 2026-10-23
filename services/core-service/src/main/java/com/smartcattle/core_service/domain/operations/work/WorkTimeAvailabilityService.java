package com.smartcattle.core_service.domain.operations.work;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.operations.shared.OperationsRepository;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.AvailabilityQuery;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.AvailabilityState;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.BusyWindow;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.MemberAvailability;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Plan;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.SlotState;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Slot;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.SourceRef;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Window;
import com.smartcattle.core_service.domain.operations.work.WorkTimeRepository.AvailabilityMember;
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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.valid;

/** An advisory snapshot, never a reservation. Commands recheck under the farm lock. */
@Service
@RequiredArgsConstructor
public class WorkTimeAvailabilityService {
    private final FarmCommandGuard guard;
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
            operations.requireSource(farm,editing);
            editedPlan=times.planForSource(farm,editing).orElse(null);
        }
        var members=times.availabilityMembers(farm,query.membershipId(),query.page(),query.size());
        var memberIds=members.items().stream().map(AvailabilityMember::id).toList();
        var unknown=policy.unknownSourcesForMembers(farm,memberIds,query.startsAt().toLocalDate(),query.searchUntil().toLocalDate());
        var slots=times.slotsForMembersPeriod(farm,memberIds,query.startsAt(),query.searchUntil());
        var plans=times.activePlansForMembers(farm,memberIds,query.startsAt().toLocalDate(),query.searchUntil().toLocalDate());
        var items=new ArrayList<MemberAvailability>();
        for(var member:members.items())items.add(evaluate(member,query,requested,editing,editedPlan,
                unknown.getOrDefault(member.id(),List.of()),slots.getOrDefault(member.id(),List.of()),plans.getOrDefault(member.id(),List.of())));
        return new PageResponse<>(List.copyOf(items),members.page());
    }

    private record Reservation(UUID owner,Window window) { }

    private MemberAvailability evaluate(AvailabilityMember member,AvailabilityQuery query,Window requested,SourceRef editing,Plan editedPlan,
                                        List<SourceRef> unknownSources,List<Slot> slots,List<Plan> plans) {
        var unknown=unknownSources.stream().filter(source->!source.equals(editing)).toList();
        Set<Reservation> released=slots.stream().filter(slot->slot.state()==SlotState.RELEASED)
                .map(slot->new Reservation(slot.roundId()==null?slot.planId():slot.roundId(),slot.window())).collect(Collectors.toSet());
        Map<Reservation,BusyWindow> busy=new LinkedHashMap<>();
        for(Plan plan:plans) {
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
