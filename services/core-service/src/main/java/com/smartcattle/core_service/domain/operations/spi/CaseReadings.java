package com.smartcattle.core_service.domain.operations.spi;

import java.util.UUID;

/**
 * The "Cập nhật thông số" a health case waits on (V202): readings showing a sign of illness put the case in the book
 * before the owner decides them, so the owner may decide them from the case too. Taking the case up (watch, treat) is
 * accepting them; refusing them, and answering readings the worker held, is done on the readings. The caller holds the
 * farm lock and transaction.
 */
public interface CaseReadings {
    /** What the case waits on: nothing, readings the owner accepts by taking the case up, or readings the worker held. */
    enum Waiting { NONE, READINGS, HELD }

    Waiting waiting(UUID farm, UUID caseId);

    /** The owner took the case up: the readings it waits on are accepted, as Đạt on them. */
    void takenUp(UUID farm, UUID caseId, UUID owner, String action);
}
