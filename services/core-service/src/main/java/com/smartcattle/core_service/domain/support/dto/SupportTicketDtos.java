package com.smartcattle.core_service.domain.support.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;
import java.util.List;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.FileSummary;

public final class SupportTicketDtos {
    private SupportTicketDtos() { }

    public enum Category { TECHNICAL, ACCOUNT, BILLING, OTHER }
    public enum Priority { LOW, NORMAL, HIGH }
    public enum Status { OPEN, IN_PROGRESS, RESOLVED, CLOSED }
    public enum SenderRole { MEMBER, ADMIN }

    public record CreateRequest(
            @NotBlank @Size(max = 200) String title,
            @NotBlank @Size(max = 10000) String content,
            @NotNull Category category,
            @NotNull Priority priority, UUID attachmentDraftId,
            @Size(max = 5) List<@NotNull UUID> attachmentIds) {
        public CreateRequest { attachmentIds=attachmentIds==null?List.of():List.copyOf(attachmentIds); }
        public CreateRequest(String title,String content,Category category,Priority priority) {
            this(title,content,category,priority,null,List.of());
        }
    }

    /** The original four-field receipt representation, including its field order. */
    public record LegacyCreate(String title,String content,Category category,Priority priority) { }

    public record Summary(UUID id, UUID farmId, UUID createdBy, String title,
            Category category, Priority priority, Status status, UUID assignedAdminId,
            Instant createdAt, Instant updatedAt, long version,
            SenderRole lastMessageBy, Instant lastMessageAt) { }

    public record Detail(UUID id, UUID farmId, UUID createdBy, String title, String content,
            Category category, Priority priority, Status status, UUID assignedAdminId,
            Instant createdAt, Instant updatedAt, long version,
            SenderRole lastMessageBy, Instant lastMessageAt, List<FileSummary> attachments) {
        public Detail { attachments=attachments==null?List.of():List.copyOf(attachments); }
        public Detail(UUID id,UUID farmId,UUID createdBy,String title,String content,Category category,Priority priority,
                Status status,UUID assignedAdminId,Instant createdAt,Instant updatedAt,long version,SenderRole lastMessageBy,Instant lastMessageAt) {
            this(id,farmId,createdBy,title,content,category,priority,status,assignedAdminId,createdAt,updatedAt,version,lastMessageBy,lastMessageAt,List.of());
        }
        public Detail withAttachments(List<FileSummary> files) {
            return new Detail(id,farmId,createdBy,title,content,category,priority,status,assignedAdminId,createdAt,updatedAt,version,lastMessageBy,lastMessageAt,files);
        }
    }
}
