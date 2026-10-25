package com.smartcattle.core_service.domain.operations.intake;

import com.smartcattle.core_service.domain.cattle.spi.CattleIntakeEffects;
import com.smartcattle.core_service.domain.operations.expense.SourceExpenseService;
import com.smartcattle.core_service.domain.operations.fcr.BatchMembershipService;
import java.time.LocalDate;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Operations owns the ordered expense and batch-history writes, never a new receipt or transaction. */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class OperationsCattleIntakeEffects implements CattleIntakeEffects {
    private final SourceExpenseService expenses;
    private final BatchMembershipService memberships;

    @Override
    public void intake(UUID farm, UUID cattle, UUID actor, UUID batch, LocalDate entry) {
        expenses.intake(farm, cattle, actor);
        memberships.intake(farm, cattle, batch, entry);
    }

    @Override
    public void reassign(UUID farm, UUID cattle, UUID batch) {
        memberships.reassign(farm, cattle, batch);
    }

    @Override
    public void voidMistakenIntake(UUID farm, UUID cattle, UUID actor) {
        expenses.voidMistakenIntake(farm, cattle, actor);
        memberships.close(farm, cattle);
    }
}
