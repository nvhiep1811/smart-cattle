package com.smartcattle.core_service.domain.farm.spi;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.util.UUID;
import lombok.Getter;

/** Subscription capacity check for an authorized, locked owner-account farm creation. */
public interface FarmCapacity {
    void requireFarmIncrease(UUID owner);

    record PlanLimit(long limit, String planName) { }

    @Getter
    class LimitReached extends AppException {
        private final PlanLimit planLimit;

        public LimitReached(long limit, String planName) {
            super(ErrorCode.FARM_LIMIT_REACHED);
            this.planLimit = new PlanLimit(limit, planName);
        }
    }
}
