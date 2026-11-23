package com.smartcattle.core_service.domain.operations.fcr;

import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

/** Internal lifecycle hooks; caller holds the farm lock and owns the command receipt. */
@Service @RequiredArgsConstructor
@Transactional(propagation=Propagation.MANDATORY)
public class BatchMembershipService {
    private final BatchMembershipRepository memberships;
    private final OperationsClock clock;

    public void intake(UUID farm,UUID cattle,UUID batch,LocalDate entry) {
        insert(farm,cattle,batch,entry.atStartOfDay(),"INTAKE");
    }
    public void reassign(UUID farm,UUID cattle,UUID batch) {
        var at=close(farm,cattle);
        insert(farm,cattle,batch,at,"REASSIGN");
    }
    public LocalDateTime close(UUID farm,UUID cattle) {
        var starts=memberships.currentStartsForUpdate(farm,cattle);
        if(starts.size()!=1)throw new IllegalStateException("Active cattle must have exactly one current membership interval");
        var now=clock.now();
        // A future-dated intake cancelled before entry is an empty interval, not a negative duration.
        var at=starts.getFirst().isAfter(now)?starts.getFirst():now;
        memberships.closeCurrent(farm,cattle,at);
        return at;
    }
    private void insert(UUID farm,UUID cattle,UUID batch,LocalDateTime from,String source) {
        memberships.insert(UUID.randomUUID(),farm,cattle,batch,from,source);
    }
}
