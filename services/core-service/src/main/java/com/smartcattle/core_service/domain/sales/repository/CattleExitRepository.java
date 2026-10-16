package com.smartcattle.core_service.domain.sales.repository;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.sql.*;
import java.time.LocalDateTime;
import java.util.UUID;
import static com.smartcattle.core_service.domain.sales.dto.CattleExitDtos.*;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.available;

@Repository
@RequiredArgsConstructor
public class CattleExitRepository {
    private final JdbcTemplate jdbc;

    public void insert(UUID farm,UUID actor,UUID id,Request request) {
        jdbc.update("""
                insert into cattle_exit_records(id,farm_id,cattle_id,exit_type,exited_at,reason,note,confirmed_by)
                values (?,?,?,?,?,?,?,?)
                """,id,farm,request.cattleId(),request.exitType().trim(),request.exitedAt(),request.reason().trim(),
                request.note()==null?null:request.note().trim(),actor);
    }

    public void markExited(UUID farm,UUID cattle,UUID actor,UUID exit) {
        int changed=jdbc.update("""
                update cattle set status='EXITED',updated_at=now()
                where farm_id=? and id=? and status='ACTIVE' and deleted_at is null
                """,farm,cattle);
        available(changed==1,"Cattle changed during exit confirmation");
        jdbc.update("insert into cattle_audit_logs(id,farm_id,cattle_id,actor_id,action) values (?,?,?,?,'EXITED')",
                UUID.randomUUID(),farm,cattle,actor);
        jdbc.update("""
                insert into operations_audit_logs(id,farm_id,actor_id,action,source_type,source_id)
                values (?,?,?,'CONFIRM','CATTLE_EXIT',?)
                """,UUID.randomUUID(),farm,actor,exit);
    }

    public Exit get(UUID farm,UUID id) {
        return jdbc.query("select * from cattle_exit_records where farm_id=? and id=?",this::map,farm,id)
                .stream().findFirst().orElseThrow(OperationsNotFoundException::new);
    }

    public PageResponse<Exit> list(UUID farm,int page,int size) {
        PageResponse.validate(page,size);
        long total=jdbc.queryForObject("select count(*) from cattle_exit_records where farm_id=?",Long.class,farm);
        var rows=jdbc.query("select * from cattle_exit_records where farm_id=? order by exited_at desc,id limit ? offset ?",
                this::map,farm,size,(long)page*size);
        return PageResponse.of(rows,page,size,total);
    }

    private Exit map(ResultSet r,int row) throws SQLException {
        return new Exit(r.getObject("id",UUID.class),r.getObject("farm_id",UUID.class),r.getObject("cattle_id",UUID.class),
                r.getString("exit_type"),r.getObject("exited_at",LocalDateTime.class),r.getString("reason"),r.getString("note"),
                r.getObject("confirmed_by",UUID.class),r.getTimestamp("created_at").toInstant());
    }
}
