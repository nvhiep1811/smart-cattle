package com.smartcattle.core_service.domain.business_tool.api;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;

/**
 * The lot is fed by its care calendar (Lịch lô): its meals are added there, with their ration in bags a head and their
 * evidence, never as a second, old-style feeding schedule that would feed it twice.
 */
public final class FeedingInCarePlan extends AppException {
    public FeedingInCarePlan() {
        super(ErrorCode.CONFLICT, "The lot is fed by its care calendar; add meals there");
    }
}
