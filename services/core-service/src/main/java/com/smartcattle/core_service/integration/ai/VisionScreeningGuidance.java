package com.smartcattle.core_service.integration.ai;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Immutable advisory snapshot. Neither clinical certainty nor a save/authorization decision. */
public record VisionScreeningGuidance(String policyVersion, List<Reason> reasonCodes,
                                      List<Action> recommendedActions) {
    public enum Reason {
        INPUT_SCOPE_NOT_VERIFIED, IMAGE_QUALITY_REVIEW, RESULT_REQUIRES_REVIEW,
        SUSPECTED_LSD, OTHER_DISEASES_NOT_EXCLUDED, LEGACY_NOT_ASSESSED
    }
    public enum Action { PROVIDE_CONTEXT_PHOTO, RETAKE_CLEAR_CLOSEUP, CONSULT_VETERINARIAN }

    public VisionScreeningGuidance {
        reasonCodes = List.copyOf(reasonCodes);
        recommendedActions = List.copyOf(recommendedActions);
        int previous = -1;
        for (Reason reason : reasonCodes) {
            if (reason.ordinal() <= previous) throw invalid();
            previous = reason.ordinal();
        }
        previous = -1;
        for (Action action : recommendedActions) {
            if (action.ordinal() <= previous) throw invalid();
            previous = action.ordinal();
        }
        if (policyVersion == null) {
            if (!reasonCodes.equals(List.of(Reason.LEGACY_NOT_ASSESSED)) || !recommendedActions.isEmpty()) throw invalid();
        } else {
            if (!policyVersion.equals("screening-guidance-v1") || reasonCodes.contains(Reason.LEGACY_NOT_ASSESSED)
                || reasonCodes.contains(Reason.SUSPECTED_LSD) == reasonCodes.contains(Reason.OTHER_DISEASES_NOT_EXCLUDED)) throw invalid();
            List<Action> expected = new ArrayList<>();
            if (reasonCodes.contains(Reason.INPUT_SCOPE_NOT_VERIFIED)) expected.add(Action.PROVIDE_CONTEXT_PHOTO);
            if (reasonCodes.contains(Reason.IMAGE_QUALITY_REVIEW)) expected.add(Action.RETAKE_CLEAR_CLOSEUP);
            if (reasonCodes.contains(Reason.RESULT_REQUIRES_REVIEW) || reasonCodes.contains(Reason.SUSPECTED_LSD))
                expected.add(Action.CONSULT_VETERINARIAN);
            if (!recommendedActions.equals(expected)) throw invalid();
        }
    }

    public static VisionScreeningGuidance legacy() {
        return new VisionScreeningGuidance(null, List.of(Reason.LEGACY_NOT_ASSESSED), List.of());
    }

    /** V1 validation is pinned to its evidence; legacy never re-evaluates a historical snapshot. */
    public void validateFor(VisionResult.Label label, VisionAssessment assessment, VisionInputAssessment input) {
        Objects.requireNonNull(label);
        Objects.requireNonNull(assessment);
        Objects.requireNonNull(input);
        if (policyVersion == null) return;
        if (assessment.status() == VisionAssessment.Status.NOT_ASSESSED) throw invalid();
        List<Reason> expected = new ArrayList<>();
        if (input.status() == VisionInputAssessment.Status.NOT_CHECKED) expected.add(Reason.INPUT_SCOPE_NOT_VERIFIED);
        if (assessment.reasonCodes().stream().anyMatch(r -> r == VisionAssessment.Reason.LOW_RESOLUTION
            || r == VisionAssessment.Reason.BLUR_SUSPECTED || r == VisionAssessment.Reason.UNDEREXPOSURE_SUSPECTED
            || r == VisionAssessment.Reason.OVEREXPOSURE_SUSPECTED)) expected.add(Reason.IMAGE_QUALITY_REVIEW);
        if (assessment.reasonCodes().contains(VisionAssessment.Reason.LOW_CONFIDENCE)
            || assessment.reasonCodes().contains(VisionAssessment.Reason.POLICY_UNAVAILABLE)) expected.add(Reason.RESULT_REQUIRES_REVIEW);
        expected.add(label == VisionResult.Label.LSD ? Reason.SUSPECTED_LSD : Reason.OTHER_DISEASES_NOT_EXCLUDED);
        if (!reasonCodes.equals(expected)) throw invalid();
    }

    private static IllegalArgumentException invalid() { return new IllegalArgumentException("Invalid vision screening guidance"); }
}
