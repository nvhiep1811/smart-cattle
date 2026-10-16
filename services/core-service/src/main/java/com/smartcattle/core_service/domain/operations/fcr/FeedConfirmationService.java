package com.smartcattle.core_service.domain.operations.fcr;

import com.smartcattle.core_service.domain.cattle.service.CattleCommandGuard;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.UUID;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.valid;
import static com.smartcattle.core_service.domain.operations.fcr.FeedConfirmationDtos.*;

@Service @RequiredArgsConstructor
public class FeedConfirmationService {
    private final CattleCommandGuard guard;
    private final FcrRepository repo;
    private final OperationsClock clock;

    @Transactional
    public Confirmation confirm(UUID farm,UUID batch,String key,Request request) {
        String route="/production-batches/"+batch+"/feed-completeness-confirmations";
        UUID id=guard.execute(farm,true,"POST",route,key,request,UUID.class,()->{
            repo.requireBatch(farm,batch);
            valid(Boolean.TRUE.equals(request.confirmed()),"Explicit confirmation is required");
            valid(request.from()!=null&&request.to()!=null&&request.from().isBefore(request.to())
                    &&Duration.between(request.from(),request.to()).compareTo(Duration.ofDays(366))<=0
                    &&!request.to().isAfter(clock.now()),"Confirmation requires a closed historical period of at most 366 days");
            UUID actor=guard.authorize(farm,true),created=UUID.randomUUID();
            repo.createConfirmation(farm,batch,created,request.from(),request.to(),actor);
            return created;
        });
        // Receipt stores identity, not stale status. Still inside the same farm-locked transaction.
        return repo.confirmation(farm,batch,id);
    }

    /** Source mutation only; caller owns transaction and farm lock. Barn logs do not imply batch data. */
    @Transactional(propagation=Propagation.MANDATORY)
    public void invalidate(UUID farm,UUID batch,LocalDateTime fedAt) {
        if(batch==null)return;
        repo.invalidateConfirmations(farm,batch,fedAt);
    }
}
