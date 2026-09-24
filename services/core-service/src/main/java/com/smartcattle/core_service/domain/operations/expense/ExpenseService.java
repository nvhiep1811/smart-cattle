package com.smartcattle.core_service.domain.operations.expense;

import com.smartcattle.core_service.common.exception.*;
import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.domain.cattle.service.CattleCommandGuard;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import com.smartcattle.core_service.common.paging.PageResponse;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.available;
import static com.smartcattle.core_service.domain.operations.expense.ExpenseDtos.*;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.valid;

@Service @RequiredArgsConstructor
public class ExpenseService {
    private final CattleCommandGuard guard;
    private final ExpenseRepository repo;
    private final TenantContext tenant;
    private final JdbcTemplate jdbc;

    @Transactional
    public Expense create(UUID farm,String key,CreateRequest r) {
        return guard.execute(farm,false,"POST","/expense-records",key,r,Expense.class,()->{
            UUID actor=guard.authorize(farm,false);
            // Assignment authorization is mandatory even when the requested scope is farm-wide.
            if(tenant.getRole()!=FarmRole.FARM_OWNER && r.workTaskId()==null)throw new AppException(ErrorCode.FORBIDDEN);
            valid((r.barnId()==null?0:1)+(r.cattleId()==null?0:1)+(r.productionBatchId()==null?0:1)<=1,"At most one expense scope");
            reference(farm,"barns",r.barnId());reference(farm,"cattle",r.cattleId());
            reference(farm,"production_batches",r.productionBatchId());reference(farm,"feed_types",r.feedTypeId());
            reference(farm,"medications",r.medicationId());
            if(r.workTaskId()!=null && !repo.assignedScope(farm,actor,tenant.getRole()==FarmRole.FARM_OWNER,r))
                throw new AppException(ErrorCode.FORBIDDEN,"Expense must match a current assigned task scope");
            UUID id=UUID.randomUUID();repo.create(farm,id,actor,r);repo.audit(farm,id,actor,"CREATE",null);
            return repo.get(farm,id);
        });
    }
    @Transactional(readOnly=true)
    public Expense get(UUID farm,UUID id) {
        UUID actor=guard.authorize(farm,false);var expense=repo.get(farm,id);
        if(tenant.getRole()!=FarmRole.FARM_OWNER&&!repo.visible(farm,id,actor))throw new OperationsNotFoundException();
        return expense;
    }
    @Transactional(readOnly=true)
    public PageResponse<Expense> list(UUID farm,int page,int size) {
        UUID actor=guard.authorize(farm,false);
        return repo.list(farm,tenant.getRole()==FarmRole.FARM_OWNER?null:actor,page,size);
    }
    @Transactional
    public Expense patch(UUID farm,UUID id,String key,PatchRequest r) {
        return guard.execute(farm,true,"PATCH","/expense-records/"+id,key,r,Expense.class,()->{
            var old=editable(farm,id);
            String category=r.category()==null?old.category():r.category().trim();
            String description=r.description()==null?old.description():r.description().trim();
            valid(!category.isBlank()&&!description.isBlank(),"Expense text must not be blank");
            repo.patch(farm,id,category,r.amount()==null?old.amount():r.amount(),r.incurredDate()==null?old.incurredDate():r.incurredDate(),description);
            // Complete successive manual snapshots are retained in immutable command receipts.
            // Audit additionally preserves prior financial values and the explicit correction reason.
            repo.audit(farm,id,guard.authorize(farm,true),"UPDATE",r.reason().trim()+"; previous amount="+old.amount()+
                    "; date="+old.incurredDate()+"; category="+old.category());
            return repo.get(farm,id);
        });
    }
    @Transactional
    public Expense voidExpense(UUID farm,UUID id,String key,VoidRequest r) {
        return guard.execute(farm,true,"POST","/expense-records/"+id+"/void",key,r,Expense.class,()->{
            editable(farm,id);UUID actor=guard.authorize(farm,true);
            repo.voidManual(farm,id,actor,r.reason().trim());repo.audit(farm,id,actor,"VOID",r.reason().trim());return repo.get(farm,id);
        });
    }
    private Expense editable(UUID farm,UUID id) {
        var expense=repo.get(farm,id);available(expense.sourceType()==null,"Source expense is changed only by source operations");
        available(expense.status().equals("ACTIVE"),"Void expense cannot be edited");return expense;
    }
    @Transactional(readOnly=true)
    public Total total(UUID farm,LocalDate from,LocalDate to) {
        guard.authorize(farm,true);
        valid(from!=null&&to!=null&&from.isBefore(to)&&ChronoUnit.DAYS.between(from,to)<=366,"Total period must be [from,to) and at most 366 days");
        return new Total(from,to,repo.total(farm,from,to));
    }
    private void reference(UUID farm,String table,UUID id) {
        if(id==null)return;
        // table is an internal literal, never a request field. SOLD/EXITED are valid financial targets.
        if(!Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from "+table+" where farm_id=? and id=?"+
                (table.equals("cattle")?" and deleted_at is null":"")+")",Boolean.class,farm,id)))throw new OperationsNotFoundException();
    }
}
