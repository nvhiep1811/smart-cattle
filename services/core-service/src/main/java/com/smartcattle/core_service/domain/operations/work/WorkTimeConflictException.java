package com.smartcattle.core_service.domain.operations.work;

import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.SourceRef;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Window;
import java.util.List;
import java.util.UUID;

/** Safe domain conflict, never a raw SQL message or an unscoped employee identity. */
public final class WorkTimeConflictException extends RuntimeException {
    public enum Reason { OVERLAP, UNVERIFIED, REPLAN_REQUIRED }
    public record Detail(UUID membershipId, Window requested, List<SourceRef> sources, Reason reason) {
        public Detail { sources = List.copyOf(sources.stream().limit(50).toList()); }
    }
    private final Detail detail;

    public WorkTimeConflictException(Reason reason, UUID member, Window window, List<SourceRef> sources) {
        super(reason == Reason.OVERLAP ? "The assignee has overlapping planned work"
                : "The assignee's work timing needs verification or replanning");
        detail = new Detail(member, window, sources, reason);
    }
    public Detail detail() { return detail; }
}
