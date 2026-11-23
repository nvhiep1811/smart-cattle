package com.smartcattle.core_service.integration.ai;

/** A model's image label, not a clinical determination of animal health. */
public record VisionResult(Label predictedLabel, double confidence, String modelVersion,
                           String diseaseName, String description, boolean isHealthy,
                           double processingTimeMs, String disclaimer, VisionAssessment assessment,
                           VisionInputAssessment inputAssessment, VisionScreeningGuidance screeningGuidance) {
    public VisionResult {
        assessment = assessment == null ? VisionAssessment.legacy() : assessment;
        assessment.validateFor(predictedLabel, confidence);
        inputAssessment = inputAssessment == null ? VisionInputAssessment.notChecked() : inputAssessment;
        screeningGuidance = screeningGuidance == null ? VisionScreeningGuidance.legacy() : screeningGuidance;
        screeningGuidance.validateFor(predictedLabel, assessment, inputAssessment);
    }
    public VisionResult(Label predictedLabel, double confidence, String modelVersion,
                        String diseaseName, String description, boolean isHealthy,
                        double processingTimeMs, String disclaimer, VisionAssessment assessment,
                        VisionInputAssessment inputAssessment) {
        this(predictedLabel, confidence, modelVersion, diseaseName, description, isHealthy,
            processingTimeMs, disclaimer, assessment, inputAssessment, VisionScreeningGuidance.legacy());
    }
    public VisionResult(Label predictedLabel, double confidence, String modelVersion,
                        String diseaseName, String description, boolean isHealthy,
                        double processingTimeMs, String disclaimer, VisionAssessment assessment) {
        this(predictedLabel, confidence, modelVersion, diseaseName, description, isHealthy,
            processingTimeMs, disclaimer, assessment, VisionInputAssessment.notChecked());
    }
    public VisionResult(Label predictedLabel, double confidence, String modelVersion,
                        String diseaseName, String description, boolean isHealthy,
                        double processingTimeMs, String disclaimer) {
        this(predictedLabel, confidence, modelVersion, diseaseName, description, isHealthy,
            processingTimeMs, disclaimer, VisionAssessment.legacy());
    }
    /** Only new dispatch boundaries normalize legacy-shaped ports; DB reads retain their snapshot. */
    public VisionResult assessedFresh() {
        if (assessment.status() != VisionAssessment.Status.NOT_ASSESSED) return this;
        return new VisionResult(predictedLabel, confidence, modelVersion, diseaseName, description,
            isHealthy, processingTimeMs, disclaimer, VisionAssessment.unavailable(null), inputAssessment, screeningGuidance);
    }
    public enum Label { LSD, HEALTHY }
}
