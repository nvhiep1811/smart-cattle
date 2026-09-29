package com.smartcattle.core_service.domain.operations.work;

import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import java.time.LocalDateTime;
import java.util.UUID;

public final class WorkTaskDtos {
    private WorkTaskDtos() { }
    public enum SourceType { STANDALONE, FEEDING, CARE, VACCINATION }
    public enum Status { PLANNED, IN_PROGRESS, COMPLETED, CANCELLED }
    public record CreateRequest(String title,String description,LocalDateTime scheduledAt,LocalDateTime dueAt,
                                Priority priority,UUID assignedMembershipId) { }
    public record PatchRequest(long expectedVersion,String title,String description,boolean descriptionPresent,
                               LocalDateTime scheduledAt,LocalDateTime dueAt,Priority priority,UUID assignedMembershipId) { }
    public record VersionRequest(long expectedVersion) { }
    public record ProgressRequest(long expectedVersion,int progressPercent,String progressNote) { }
    public record CompleteRequest(long expectedVersion,String result) { }
    public record CancelRequest(long expectedVersion,String reason) { }
    public record Filter(Status status,SourceType sourceType,UUID assignedMembershipId,LocalDateTime from,LocalDateTime to) { }
}
