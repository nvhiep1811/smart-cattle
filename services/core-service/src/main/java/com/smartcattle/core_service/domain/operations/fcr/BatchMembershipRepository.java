package com.smartcattle.core_service.domain.operations.fcr;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class BatchMembershipRepository {
    private final JdbcTemplate jdbc;
    public List<LocalDateTime> currentStartsForUpdate(UUID farm,UUID cattle) {
        return jdbc.query("select effective_from from cattle_batch_memberships where farm_id=? and cattle_id=? and effective_to is null for update",
                (r,n)->r.getTimestamp(1).toLocalDateTime(),farm,cattle);
    }
    public void closeCurrent(UUID farm,UUID cattle,LocalDateTime at) {
        jdbc.update("update cattle_batch_memberships set effective_to=? where farm_id=? and cattle_id=? and effective_to is null",at,farm,cattle);
    }
    public void insert(UUID id,UUID farm,UUID cattle,UUID batch,LocalDateTime from,String source) {
        jdbc.update("insert into cattle_batch_memberships(id,farm_id,cattle_id,production_batch_id,effective_from,source) values (?,?,?,?,?,?)",
                id,farm,cattle,batch,from,source);
    }
}
