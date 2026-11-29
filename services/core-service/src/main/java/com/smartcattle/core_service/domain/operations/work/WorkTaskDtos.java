package com.smartcattle.core_service.domain.operations.work;

import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.LocalDateTime;
import java.util.UUID;

public final class WorkTaskDtos {
    private WorkTaskDtos() { }
    public enum SourceType { STANDALONE, FEEDING, CARE, VACCINATION }
    public enum Status { PLANNED, IN_PROGRESS, COMPLETED, CANCELLED }
    public record AssigneeOption(UUID membershipId, String displayName) {}
    public record CreateRequest(String title,String description,LocalDateTime scheduledAt,LocalDateTime dueAt,
                                Priority priority,UUID assignedMembershipId,@JsonInclude(JsonInclude.Include.NON_NULL) LocalDateTime busyUntil) {
        public CreateRequest(String title,String description,LocalDateTime scheduledAt,LocalDateTime dueAt,Priority priority,UUID member) {
            this(title,description,scheduledAt,dueAt,priority,member,null);
        }
    }
    public record PatchRequest(long expectedVersion,String title,String description,boolean descriptionPresent,
                               LocalDateTime scheduledAt,LocalDateTime dueAt,Priority priority,UUID assignedMembershipId,@JsonInclude(JsonInclude.Include.NON_NULL) LocalDateTime busyUntil) {
        public PatchRequest(long version,String title,String description,boolean present,LocalDateTime at,LocalDateTime due,Priority priority,UUID member) {
            this(version,title,description,present,at,due,priority,member,null);
        }
    }
    public record VersionRequest(long expectedVersion) { }
    public record ProgressRequest(long expectedVersion,int progressPercent,String progressNote) { }
    public record CompleteRequest(long expectedVersion,String result) { }
    public record CancelRequest(long expectedVersion,String reason) { }
    public record Filter(Status status,SourceType sourceType,UUID assignedMembershipId,LocalDateTime from,LocalDateTime to) { }
}
