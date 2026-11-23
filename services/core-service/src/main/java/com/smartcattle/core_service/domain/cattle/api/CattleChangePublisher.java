package com.smartcattle.core_service.domain.cattle.api;

import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.CattleResponse;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.GrowthResponse;
import java.util.UUID;

/** Publish under the producer's existing farm lock and transaction, never after commit. */
public interface CattleChangePublisher {
    void cattle(UUID actor, CattleResponse row);
    void growth(UUID farm, UUID actor, GrowthResponse row);
    void deletedCattle(UUID farm, UUID actor, UUID id);
}
