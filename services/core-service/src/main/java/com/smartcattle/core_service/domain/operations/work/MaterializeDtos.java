package com.smartcattle.core_service.domain.operations.work;

import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

public final class MaterializeDtos {
    private MaterializeDtos() {}
    public record MaterializeRequest(@NotNull LocalDate from,@NotNull LocalDate to) {}
    public record Diagnostic(WorkTaskDtos.SourceType sourceType,UUID sourceId,LocalDateTime occurrenceAt,String reason) { }
    public record MaterializeResponse(LocalDate from,LocalDate to,int matchedSchedules,int matchedOccurrences,int createdTasks,
                                      int issuesTotal,boolean diagnosticsTruncated,List<Diagnostic> diagnostics) {
        public MaterializeResponse(LocalDate from,LocalDate to,int matchedSchedules,int matchedOccurrences,int createdTasks) {
            this(from,to,matchedSchedules,matchedOccurrences,createdTasks,0,false,List.of());
        }
    }
}
