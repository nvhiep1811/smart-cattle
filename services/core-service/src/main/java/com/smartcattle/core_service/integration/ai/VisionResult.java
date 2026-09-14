package com.smartcattle.core_service.integration.ai;

/** A model's image label, not a clinical determination of animal health. */
public record VisionResult(Label predictedLabel, double confidence, String modelVersion,
                           String diseaseName, String description, boolean isHealthy,
                           double processingTimeMs, String disclaimer) {
    public enum Label { LSD, HEALTHY }
}
