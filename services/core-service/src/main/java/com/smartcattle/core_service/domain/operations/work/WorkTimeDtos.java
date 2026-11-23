package com.smartcattle.core_service.domain.operations.work;

import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.SourceType;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Max;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Objects;
import java.util.UUID;
import java.util.List;
import java.util.Map;

/** Planned business time is local; it is not an audit timestamp or a deadline. */
public final class WorkTimeDtos {
    private WorkTimeDtos() { }

    public enum TimingState { UNSCHEDULED, RESERVED, RELEASED, REPLAN_REQUIRED }
    public enum AvailabilityState { AVAILABLE, CONFLICT, UNVERIFIED }
    public enum SlotState { RESERVED, RELEASED }
    public record TimingRequest(@NotNull @PositiveOrZero Long expectedVersion,
                                @JsonInclude(JsonInclude.Include.NON_NULL) @Min(1) @Max(1440) Integer durationMinutes,
                                @JsonInclude(JsonInclude.Include.NON_NULL) LocalDateTime busyUntil,
                                @JsonInclude(JsonInclude.Include.NON_NULL) LocalTime scheduledTime,
                                @JsonInclude(JsonInclude.Include.NON_NULL) LocalDate effectiveFrom) { }
    public record RoundRequest(@NotNull List<UUID> feedingScheduleIds,@NotNull Map<UUID,Long> expectedPlanVersions,
                               @NotNull LocalDate effectiveFrom,@NotNull UUID assignedMembershipId) { }
    public record Placement(@NotNull UUID feedingScheduleId,@NotNull @PositiveOrZero Long expectedPlanVersion,
                            @NotNull UUID assignedMembershipId,@NotNull LocalTime scheduledTime,@NotNull @Min(1) @Max(1440) Integer durationMinutes) { }
    public record SplitRequest(@NotNull @PositiveOrZero Long expectedVersion,@NotNull LocalDate effectiveFrom,@NotNull List<Placement> placements) { }
    public record RoundView(ExecutionRound round,List<Plan> plans) { }
    public record SlotAttempt(Slot slot,WorkTimeConflictException.Reason reason) { }
    public record TimingResult(TimingState timingState,UUID slotId,String reason) { }
    public record AvailabilityQuery(LocalDateTime startsAt,LocalDateTime endsAt,LocalDateTime searchUntil,
                                     UUID membershipId,int page,int size,SourceType editingSourceType,UUID editingSourceId) { }
    public record BusyWindow(SourceRef source,UUID executionRoundId,Window window) { }
    public record MemberAvailability(UUID membershipId,String fullName,AvailabilityState state,boolean availabilityVerified,
                                     List<BusyWindow> busy,int busyTotal,boolean busyTruncated,
                                     List<SourceRef> unknownSources,int unknownTotal,boolean unknownTruncated,LocalDateTime nextFreeStart) { }

    public record Window(LocalDateTime startsAt, LocalDateTime endsAt) {
        public Window {
            if (startsAt == null || endsAt == null || !endsAt.isAfter(startsAt)
                    || startsAt.getYear()<1 || startsAt.getYear()>9999 || endsAt.getYear()<1 || endsAt.getYear()>9999
                    || Duration.between(startsAt, endsAt).compareTo(Duration.ofDays(1)) > 0
                    || startsAt.getNano() % 1_000 != 0 || endsAt.getNano() % 1_000 != 0) {
                throw new IllegalArgumentException("A work window must have precise, positive bounds within 24 hours");
            }
        }
        public Duration duration() { return Duration.between(startsAt, endsAt); }
    }

    public record Rule(LocalDate firstDate, LocalDate lastDate, LocalTime startTime,
                       int durationMinutes, boolean daily) {
        public Rule {
            if (firstDate == null || startTime == null || durationMinutes < 1 || durationMinutes > 1_440
                    || firstDate.getYear()<1 || firstDate.getYear()>9999
                    || lastDate!=null && (lastDate.getYear()<1 || lastDate.getYear()>9999)
                    || startTime.getNano() % 1_000 != 0
                    || (lastDate != null && lastDate.isBefore(firstDate))
                    || (!daily && !firstDate.equals(lastDate))) {
                throw new IllegalArgumentException("A work rule requires an explicit valid time and duration");
            }
        }
        public boolean includes(LocalDate date) {
            return date != null && !date.isBefore(firstDate) && (lastDate == null || !date.isAfter(lastDate));
        }
        public Window occurrence(LocalDate date) {
            if (!includes(date)) throw new IllegalArgumentException("Occurrence is outside the work rule");
            LocalDateTime start = date.atTime(startTime);
            return new Window(start, start.plusMinutes(durationMinutes));
        }
    }

    public record SourceRef(SourceType type, UUID id) {
        public SourceRef { Objects.requireNonNull(type); Objects.requireNonNull(id); }
    }
    public record Plan(UUID id, UUID farmId, SourceRef source, UUID assignedMembershipId, Rule rule,
                       LocalDate effectiveFrom, long version, UUID executionRoundId, Window standaloneWindow) {
        public Plan(UUID id, UUID farmId, SourceRef source, UUID assignedMembershipId, Rule rule,
                    LocalDate effectiveFrom, long version, UUID executionRoundId) {
            this(id, farmId, source, assignedMembershipId, rule, effectiveFrom, version, executionRoundId, null);
        }
    }
    public record Slot(UUID id, UUID farmId, UUID planId, UUID roundId, UUID assignedMembershipId,
                       LocalDateTime occurrenceAt, Window window, SlotState state, Instant createdAt) { }
    public record ExecutionRound(UUID id, UUID farmId, UUID assignedMembershipId, Rule rule,
                                 LocalDate effectiveFrom, long version) { }
}
