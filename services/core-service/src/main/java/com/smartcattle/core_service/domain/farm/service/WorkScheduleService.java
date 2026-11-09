package com.smartcattle.core_service.domain.farm.service;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.farm.dto.WorkScheduleDtos.Break;
import com.smartcattle.core_service.domain.farm.dto.WorkScheduleDtos.ScheduleRequest;
import com.smartcattle.core_service.domain.farm.dto.WorkScheduleDtos.WorkSchedule;
import com.smartcattle.core_service.domain.farm.repository.WorkScheduleRepository;
import java.time.Instant;
import java.time.LocalTime;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Any active member reads the farm's working day; only the owner replaces it. */
@Service
@RequiredArgsConstructor
public class WorkScheduleService {
    private final FarmCommandGuard guard;
    private final WorkScheduleRepository schedules;

    /** Empty until the owner sets one; there is no implied default schedule. */
    @Transactional(readOnly = true)
    public WorkSchedule get(UUID farmId) {
        guard.authorize(farmId, false);
        return schedules.find(farmId).orElse(null);
    }

    @Transactional
    public WorkSchedule replace(UUID farmId, ScheduleRequest request) {
        UUID actor = guard.lock(farmId, true);
        ScheduleRequest normalized = validate(request);
        schedules.replace(farmId, normalized, actor, Instant.now());
        return schedules.find(farmId).orElseThrow();
    }

    /** Whole minutes; breaks lie strictly inside the shift and do not touch or overlap. */
    private ScheduleRequest validate(ScheduleRequest request) {
        if (!wholeMinute(request.startsAt()) || !wholeMinute(request.endsAt())
                || !request.startsAt().isBefore(request.endsAt())) {
            throw new AppException(ErrorCode.INVALID_INPUT, "A shift needs whole-minute times with start before end");
        }
        List<Break> breaks = request.breaks().stream().sorted(Comparator.comparing(Break::startsAt)).toList();
        LocalTime previousEnd = request.startsAt();
        for (Break pause : breaks) {
            if (!wholeMinute(pause.startsAt()) || !wholeMinute(pause.endsAt())
                    || !pause.startsAt().isAfter(previousEnd) || !pause.startsAt().isBefore(pause.endsAt())
                    || !pause.endsAt().isBefore(request.endsAt())) {
                throw new AppException(ErrorCode.INVALID_INPUT,
                        "Breaks must be whole minutes, inside the shift, and must not touch or overlap");
            }
            previousEnd = pause.endsAt();
        }
        return new ScheduleRequest(request.startsAt(), request.endsAt(), breaks);
    }

    private static boolean wholeMinute(LocalTime time) {
        return time.getSecond() == 0 && time.getNano() == 0;
    }
}
