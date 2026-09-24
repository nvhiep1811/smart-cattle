package com.smartcattle.core_service.domain.operations.health;

import com.smartcattle.core_service.domain.cattle.repository.CattleRepository;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.Status;
import com.smartcattle.core_service.domain.operations.shared.OperationsPolicy;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import java.time.LocalDateTime;
import java.util.UUID;

@Repository @RequiredArgsConstructor
public class HealthRepository {
    private final CattleRepository cattle;
    private final OperationsPolicy policy;
    public void activeCattle(UUID farm,UUID id) {
        OperationsPolicy.available(cattle.get(farm,id).status()==Status.ACTIVE,"Cattle is inactive");
    }
    public void actualCattle(UUID farm,UUID id,LocalDateTime at) {
        var row=cattle.get(farm,id);
        OperationsPolicy.available(row.status()==Status.ACTIVE,"Cattle is inactive");
        policy.actual(at);
        OperationsPolicy.valid(!at.toLocalDate().isBefore(row.entryDate()),"Actual event precedes intake");
    }
}
