package com.smartcattle.core_service.integration.ai;

import java.util.Objects;

/** Immutable scope evidence, separate from clinical confidence and quality warnings. */
public record VisionInputAssessment(Status status, String gateModelVersion, String gatePolicyVersion) {
    public VisionInputAssessment {
        Objects.requireNonNull(status);
        if (status == Status.ACCEPTED) {
            if (!version(gateModelVersion) || !version(gatePolicyVersion)) {
                throw new IllegalArgumentException("Accepted input requires valid scope versions");
            }
        } else if (gateModelVersion != null || gatePolicyVersion != null) {
            throw new IllegalArgumentException("Unchecked input cannot claim scope versions");
        }
    }

    private static boolean version(String value) {
        return value != null && value.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,99}");
    }

    public static VisionInputAssessment notChecked() {
        return new VisionInputAssessment(Status.NOT_CHECKED, null, null);
    }

    public enum Status { ACCEPTED, NOT_CHECKED }
}
