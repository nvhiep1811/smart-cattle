package com.smartcattle.core_service.domain.cattle.api;

import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.CreateCattleRequest;
import java.util.UUID;

/** Cattle joining the herd from an accepted intake (nhập bò); the caller holds the farm lock. */
public interface CattleAdmissions {
    UUID admit(UUID farm, UUID actor, CreateCattleRequest request);
}
