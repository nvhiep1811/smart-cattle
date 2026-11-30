package com.smartcattle.core_service.domain.operations.work;

import java.util.Optional;
import java.util.UUID;

/**
 * What a lot handover did to a task (bàn giao lô, spec 2026-11-29): work owns the start of a task, the lot's handover
 * remembers who it moved the task from. Implemented by the care-plan module.
 */
public interface HandedOverWork {
    /** The task's last handover move, when nothing came after it: who it went from and to. */
    Optional<Move> lastMove(UUID farm, UUID task);

    /** The old keeper took the task back (they did it while offline); the task is now at this version. */
    void tookBack(UUID farm, UUID task, UUID from, UUID to, long version);

    /** Whether the task's last handover line is this member taking it back at this version. */
    boolean tookBackAt(UUID farm, UUID task, UUID member, long version);

    record Move(UUID from, UUID to) { }
}
