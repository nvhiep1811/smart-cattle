package com.smartcattle.core_service.integration.ai;

import java.util.List;
import java.util.Objects;

/** Immutable operational warning snapshot, not a clinical accuracy guarantee. */
public record VisionAssessment(Status status, List<Reason> reasonCodes, String policyVersion,
                               Double confidenceWarningThreshold, QualityMetrics qualityMetrics) {
    public enum Status { NO_WARNING, NEEDS_REVIEW, NOT_ASSESSED }
    public enum Reason {
        LOW_CONFIDENCE, LOW_RESOLUTION, BLUR_SUSPECTED, UNDEREXPOSURE_SUSPECTED,
        OVEREXPOSURE_SUSPECTED, POLICY_UNAVAILABLE, LEGACY_NOT_ASSESSED
    }
    public record QualityMetrics(int shortEdgePx, double sharpnessVariance, double meanLuminance) {
        public QualityMetrics {
            if (shortEdgePx < 1 || !Double.isFinite(sharpnessVariance) || sharpnessVariance < 0
                || sharpnessVariance > 1040400 || !Double.isFinite(meanLuminance)
                || meanLuminance < 0 || meanLuminance > 255) throw invalid();
        }
    }
    public VisionAssessment {
        Objects.requireNonNull(status);
        reasonCodes = List.copyOf(reasonCodes);
        int previous = -1;
        for (Reason reason : reasonCodes) {
            if (reason.ordinal() <= previous) throw invalid();
            previous = reason.ordinal();
        }
        if (status == Status.NOT_ASSESSED) {
            if (!reasonCodes.equals(List.of(Reason.LEGACY_NOT_ASSESSED)) || policyVersion != null
                || confidenceWarningThreshold != null || qualityMetrics != null) throw invalid();
        } else {
            if (reasonCodes.contains(Reason.LEGACY_NOT_ASSESSED)
                || (status == Status.NO_WARNING) != reasonCodes.isEmpty()) throw invalid();
            boolean unavailable = reasonCodes.contains(Reason.POLICY_UNAVAILABLE);
            if (unavailable) {
                if (policyVersion != null || confidenceWarningThreshold != null
                    || reasonCodes.stream().anyMatch(r -> r != Reason.POLICY_UNAVAILABLE && r != Reason.LOW_RESOLUTION))
                    throw invalid();
            } else if (policyVersion == null || !policyVersion.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,99}")
                || confidenceWarningThreshold == null || !Double.isFinite(confidenceWarningThreshold)
                || confidenceWarningThreshold < 0 || confidenceWarningThreshold > 100 || qualityMetrics == null) throw invalid();
            if (qualityMetrics == null ? reasonCodes.contains(Reason.LOW_RESOLUTION)
                : reasonCodes.contains(Reason.LOW_RESOLUTION) != (qualityMetrics.shortEdgePx() < 224)) throw invalid();
        }
    }
    public static VisionAssessment legacy() {
        return new VisionAssessment(Status.NOT_ASSESSED, List.of(Reason.LEGACY_NOT_ASSESSED), null, null, null);
    }
    public static VisionAssessment unavailable(QualityMetrics metrics) {
        return new VisionAssessment(Status.NEEDS_REVIEW, metrics != null && metrics.shortEdgePx() < 224
            ? List.of(Reason.LOW_RESOLUTION, Reason.POLICY_UNAVAILABLE) : List.of(Reason.POLICY_UNAVAILABLE), null, null, metrics);
    }
    public void validateFor(VisionResult.Label label, double confidence) {
        Objects.requireNonNull(label);
        if (!Double.isFinite(confidence) || confidence < 0 || confidence > 100) throw invalid();
        if (confidenceWarningThreshold != null
            && reasonCodes.contains(Reason.LOW_CONFIDENCE) != (confidence < confidenceWarningThreshold)) throw invalid();
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("Invalid vision assessment"); }
}
