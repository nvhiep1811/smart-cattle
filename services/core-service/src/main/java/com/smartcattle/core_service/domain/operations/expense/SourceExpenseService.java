package com.smartcattle.core_service.domain.operations.expense;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;

/** Internal source hooks: callers hold the farm lock. No dependency on a source service or nested command receipt. */
@Service @RequiredArgsConstructor
@Transactional(propagation=Propagation.MANDATORY)
public class SourceExpenseService {
    private final SourceExpenseRepository sources;
    private final ExpenseRepository expenses;

    /** Only called after the cattle command has validated an unused mistaken profile. */
    public void voidMistakenIntake(UUID farm,UUID cattle,UUID actor) {
        String reason="Unused mistaken cattle profile deleted";
        var ids=sources.voidMistakenIntake(farm,cattle,actor,reason);
        for(UUID id:ids)expenses.audit(farm,id,actor,"VOID",reason);
    }

    public void intake(UUID farm,UUID cattle,UUID actor) {
        UUID id=UUID.randomUUID();
        int count=sources.insertIntake(id,farm,cattle);
        if(count==1)expenses.audit(farm,id,actor,"CREATE","Frozen intake purchase price");
    }
    public void feed(UUID farm,UUID source,UUID actor) {
        UUID id=UUID.randomUUID();
        int count=sources.insertFeed(id,farm,source);
        if(count==1)expenses.audit(farm,id,actor,"CREATE","Frozen feed cost");
        var voided=sources.voidFeed(farm,source);
        for(var row:voided)expenses.audit(farm,row.id(),actor,"VOID",row.reason());
    }
    public void treatment(UUID farm,UUID source,UUID actor) {
        UUID id=UUID.randomUUID();
        int count=sources.insertTreatment(id,farm,source);
        if(count==1)expenses.audit(farm,id,actor,"CREATE","Frozen treatment cost");
    }

    public void clinicalTreatmentChanged(UUID farm,UUID source,UUID actor,String reason,boolean voided) {
        // A new correction can repair a missing legacy source expense, but never creates one on void.
        if(!voided)treatment(farm,source,actor);
        for(UUID id:sources.reconcileTreatment(farm,source,actor,reason))
            expenses.audit(farm,id,actor,voided?"VOID":"UPDATE",reason);
    }
}
