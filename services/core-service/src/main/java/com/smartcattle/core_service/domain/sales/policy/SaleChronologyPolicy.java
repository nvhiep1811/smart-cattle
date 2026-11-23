package com.smartcattle.core_service.domain.sales.policy;

import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import com.smartcattle.core_service.domain.sales.repository.SaleChronologyRepository;
import com.smartcattle.core_service.domain.sales.repository.SaleChronologyRepository.ChronologySnapshot;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.*;

/** Caller holds the farm lock. Actual per-cattle chronology, never audit timestamps or future schedules. */
@Component @RequiredArgsConstructor
public class SaleChronologyPolicy {
    private final SaleChronologyRepository chronology;
    private final OperationsClock clock;
    public String check(UUID farm,UUID cattle,LocalDateTime at) {
        return prepareChecks(farm, List.of(cattle), at).check(cattle);
    }

    /** Request-local snapshot: keep it inside the caller's farm-locked transaction. */
    public Checks prepareChecks(UUID farm, Collection<UUID> cattleIds, LocalDateTime at) {
        valid(at!=null&&!at.isAfter(clock.now())&&at.getNano()%1000==0,"Terminal event time must not be future and supports at most microsecond precision");
        Objects.requireNonNull(at);
        return new Checks(chronology.lockSnapshots(farm, cattleIds.stream().distinct().sorted().toList()), at);
    }
    /** Ends the cow's current lot history at the event; returns the lot it was in (null without one). */
    public UUID closeAt(UUID farm,UUID cattle,LocalDateTime at) {
        var closed=chronology.closeCurrentMembership(farm,cattle,at);
        available(closed!=null,"Current batch history changed before confirmation");
        return closed.lot();
    }
    public static final class Checks {
        private final Map<UUID, ChronologySnapshot> snapshots;
        private final LocalDateTime at;
        private Checks(Map<UUID, ChronologySnapshot> snapshots, LocalDateTime at) {
            this.snapshots=snapshots; this.at=at;
        }
        public String check(UUID cattle) {
            var current=snapshots.get(cattle);
            if(current==null) throw new OperationsNotFoundException();
            valid(!at.toLocalDate().isBefore(current.entryDate()),"Terminal event must not precede cattle intake");
            available(current.status().equals("ACTIVE"),"Cattle is no longer active: "+current.code());
            available(!current.terminal(),"Cattle already has a terminal record: "+current.code());
            available(current.currentStarts().size()==1&&!current.currentStarts().getFirst().isAfter(at),
                    "Terminal event precedes known current batch history: "+current.code());
            available(current.latestEvent()==null||!current.latestEvent().isAfter(at),
                    "Recorded animal activity is later than terminal event: "+current.code());
            return current.code();
        }
    }
}
