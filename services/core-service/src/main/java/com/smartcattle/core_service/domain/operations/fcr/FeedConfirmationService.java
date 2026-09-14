package com.smartcattle.core_service.domain.operations.fcr;

import com.smartcattle.core_service.domain.cattle.service.CattleCommandGuard;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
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
    private final JdbcTemplate jdbc;
    private final OperationsClock clock;

    @Transactional
    public Confirmation confirm(UUID farm,UUID batch,String key,Request request) {
        String route="/production-batches/"+batch+"/feed-completeness-confirmations";
        UUID id=guard.execute(farm,true,"POST",route,key,request,UUID.class,()->{
            if(!Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from production_batches where farm_id=? and id=?)",Boolean.class,farm,batch)))
                throw new OperationsNotFoundException();
            valid(Boolean.TRUE.equals(request.confirmed()),"Explicit confirmation is required");
            valid(request.from()!=null&&request.to()!=null&&request.from().isBefore(request.to())
                    &&Duration.between(request.from(),request.to()).compareTo(Duration.ofDays(366))<=0
                    &&!request.to().isAfter(clock.now()),"Confirmation requires a closed historical period of at most 366 days");
            UUID actor=guard.authorize(farm,true),created=UUID.randomUUID();
            jdbc.update("insert into batch_feed_revisions(farm_id,production_batch_id,revision) values (?,?,0) on conflict do nothing",farm,batch);
            jdbc.update("""
                    insert into feed_completeness_confirmations(id,farm_id,production_batch_id,period_from,period_to,source_revision,confirmed_by)
                    select ?,farm_id,production_batch_id,?,?,revision,? from batch_feed_revisions where farm_id=? and production_batch_id=?
                    """,created,request.from(),request.to(),actor,farm,batch);
            jdbc.update("insert into operations_audit_logs(id,farm_id,actor_id,action,source_type,source_id,detail) values (?,?,?,'CONFIRM','FEED_CONFIRMATION',?,?)",
                    UUID.randomUUID(),farm,actor,created,"Owner attested feed completeness for ["+request.from()+","+request.to()+")");
            return created;
        });
        // Receipt stores identity, not stale status. Still inside the same farm-locked transaction.
        return jdbc.query("select * from feed_completeness_confirmations where farm_id=? and production_batch_id=? and id=?",(r,n)->{
            var invalidated=r.getTimestamp("invalidated_at");
            return new Confirmation(r.getObject("id",UUID.class),batch,r.getTimestamp("period_from").toLocalDateTime(),
                    r.getTimestamp("period_to").toLocalDateTime(),r.getLong("source_revision"),r.getObject("confirmed_by",UUID.class),
                    r.getTimestamp("confirmed_at").toInstant(),invalidated==null,invalidated==null?null:invalidated.toInstant());
        },farm,batch,id).stream().findFirst().orElseThrow(OperationsNotFoundException::new);
    }

    /** Source mutation only; caller owns transaction and farm lock. Barn logs do not imply batch data. */
    @Transactional(propagation=Propagation.MANDATORY)
    public void invalidate(UUID farm,UUID batch,LocalDateTime fedAt) {
        if(batch==null)return;
        jdbc.update("""
                insert into batch_feed_revisions(farm_id,production_batch_id,revision) values (?,?,1)
                on conflict(farm_id,production_batch_id) do update set revision=batch_feed_revisions.revision+1
                """,farm,batch);
        jdbc.update("""
                update feed_completeness_confirmations set invalidated_at=now()
                where farm_id=? and production_batch_id=? and invalidated_at is null and period_from<=? and period_to>?
                """,farm,batch,fedAt,fedAt);
    }
}
