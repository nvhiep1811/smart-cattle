package com.smartcattle.core_service.domain.operations.shared;
import com.smartcattle.core_service.common.exception.*;
import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import java.time.LocalDateTime;
import java.util.UUID;

@Component @RequiredArgsConstructor
public class OperationsPolicy {
    private final JdbcTemplate jdbc;
    private final TenantContext tenant;
    private final OperationsClock clock;
    public static void valid(boolean condition,String message) {if(!condition)throw new AppException(ErrorCode.INVALID_INPUT,message);}
    public static void available(boolean condition,String message) {if(!condition)throw new AppException(ErrorCode.CONFLICT,message);}
    public void assignee(UUID farm,UUID id) {
        if(id==null)return;
        var rows=jdbc.query("select m.status,u.enabled from farm_memberships m join users u on u.id=m.user_id where m.farm_id=? and m.id=?",
                (r,n)->r.getString(1).equals("ACTIVE")&&r.getBoolean(2),farm,id);
        if(rows.isEmpty())throw new OperationsNotFoundException();available(rows.getFirst(),"Assignee must be active");
    }
    public void scope(UUID farm,UUID barn,UUID other,boolean care) {
        valid((barn!=null) != (other!=null),care?"Exactly barnId XOR cattleId":"Exactly barnId XOR productionBatchId");
        String table=barn!=null?"barns":care?"cattle":"production_batches";
        UUID id=barn!=null?barn:other;
        var rows=jdbc.query("select status from "+table+" where farm_id=? and id=?"+(table.equals("cattle")?" and deleted_at is null":""),(r,n)->r.getString(1),farm,id);
        if(rows.isEmpty())throw new OperationsNotFoundException();available(rows.getFirst().equals("ACTIVE"),"Scope is inactive");
        if(care&&barn!=null) available(Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from cattle where farm_id=? and barn_id=? and status='ACTIVE' and deleted_at is null)",Boolean.class,farm,barn)),"Care barn must contain active cattle");
    }
    public void executor(UUID assignee) {
        if(tenant.getRole()!=FarmRole.FARM_OWNER && (assignee==null || !assignee.equals(tenant.getMembershipId())))throw new AppException(ErrorCode.FORBIDDEN);
    }
    public void actual(LocalDateTime at) {valid(at!=null&&!at.isAfter(clock.now()),"Actual event cannot be in the future");}
}
