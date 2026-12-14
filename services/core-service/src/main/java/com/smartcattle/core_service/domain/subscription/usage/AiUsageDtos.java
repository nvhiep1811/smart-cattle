package com.smartcattle.core_service.domain.subscription.usage;

import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicySnapshot;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

/** Monthly accounting contracts; null limit is interpreted only with its explicit state. */
public final class AiUsageDtos {
    private AiUsageDtos() {}

    public enum AiMeter { AGENT, VISION }
    public enum AiOperationKind {
        AGENT_MESSAGE, AGENT_DRAFT, VISION_PREVIEW,
        /** An AI skin scan of a cow at its intake, before it is in the herd: the vision meter. */
        INTAKE_SCAN;
        public AiMeter meter() { return this == VISION_PREVIEW || this == INTAKE_SCAN ? AiMeter.VISION : AiMeter.AGENT; }
    }
    public enum AiOperationState { RESERVED, DISPATCHED, UNCERTAIN, SUCCEEDED, FAILED, ABANDONED }
    public enum AiUsagePolicyState { EXPLICIT, LEGACY_UNMETERED, UNCONFIGURED }
    public record AiPeriod(Instant start, Instant end) {
        public AiPeriod {
            if (start == null || end == null) throw new IllegalArgumentException("AI period is required");
            YearMonth month = YearMonth.from(start.atOffset(ZoneOffset.UTC));
            if (!start.equals(month.atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC))
                    || !end.equals(month.plusMonths(1).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC))) {
                throw new IllegalArgumentException("AI period must be one UTC calendar month");
            }
        }
        public static AiPeriod at(Instant at) {
            YearMonth month = YearMonth.from(at.atOffset(ZoneOffset.UTC));
            return new AiPeriod(month.atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC),
                    month.plusMonths(1).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC));
        }
    }
    public record AiQuota(AiUsagePolicyState state, Long limit, PolicySnapshot snapshot,
            Instant purchasedCoverageEnd) {}
    public record AiRequest(UUID farmId, UUID actorId, AiOperationKind kind,
            UUID targetId, String requestKey, String fingerprint) {}
    public record AiResultRef(AiOperationKind kind, UUID resourceId, String draftKind,
            String safeDraftMessage, UUID proposalId) {}
    public record AiCompletion<T>(T response, AiResultRef result) {}
    public record AiMeterUsage(AiMeter meter, AiUsagePolicyState state, Long limit, long used,
            long reserved, Long remaining, Instant purchasedCoverageEnd,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) Instant windowStartsAt,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) Instant windowResetsAt,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) Integer windowHours,
            @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) Long addonBalance) {
        public AiMeterUsage(AiMeter meter, AiUsagePolicyState state, Long limit, long used,
                long reserved, Long remaining, Instant purchasedCoverageEnd) {
            this(meter, state, limit, used, reserved, remaining, purchasedCoverageEnd, null, null, null, null);
        }
    }
    public record AiUsageView(AiPeriod period, List<AiMeterUsage> meters) {}
    /** Public reference only: deliberately excludes generated draft text and internal dispatch proof. */
    public record AiOperationResultRef(AiOperationKind kind, UUID resourceId, String draftKind, UUID proposalId) {}
    public record AiOperationView(UUID id, AiOperationKind kind, AiOperationState state,
            AiPeriod period, Instant deadline, AiOperationResultRef result, String errorCode) {}
    public sealed interface AiAdmission permits Accepted, Replay, Pending, Terminal {}
    public record Accepted(AiAdmissionHandle handle) implements AiAdmission {}
    public record Replay(AiResultRef result) implements AiAdmission {}
    public record Pending(UUID operationId, Instant deadline) implements AiAdmission {}
    public record Terminal(String errorCode) implements AiAdmission {}

    public static Long remaining(Long limit, long used, long reserved) {
        if (used < 0 || reserved < 0 || (limit != null && limit < 0)) {
            throw new IllegalArgumentException("AI usage counters must be nonnegative");
        }
        if (limit == null) return null;
        if (used >= limit || reserved >= limit - used) return 0L;
        return limit - used - reserved;
    }
}
