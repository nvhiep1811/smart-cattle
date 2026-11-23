package com.smartcattle.core_service.domain.reporting.dto;

import java.time.LocalDateTime;
import java.util.UUID;

/** A cow's or a lot's history (Hồ sơ đàn bò): what was done to it and when, newest first, in Vietnamese. */
public final class HistoryDtos {
    private HistoryDtos() {}

    /**
     * kind: INTAKE, JOIN, LEAVE, WEIGH, TEMP (a reading), READINGS (a worker's "Cập nhật thông số" the owner accepted:
     * temperature, weight, condition, skin, note, in one line), REPORT, CASE (an owner's decision on a case), TREAT,
     * VACCINE, MOVE, SALE, EXIT. by: who recorded it (absent for a lot's grouped lines). cattleId/cattleCode: the cow a
     * lot's line is about, when it is about one. taskId: the readings work whose photos go with the line.
     */
    public record Event(String kind, LocalDateTime at, String title, String detail, String by, UUID cattleId, String cattleCode,
                        UUID taskId) {}
}
