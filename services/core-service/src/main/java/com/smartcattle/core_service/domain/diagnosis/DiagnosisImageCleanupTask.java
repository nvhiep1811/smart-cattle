package com.smartcattle.core_service.domain.diagnosis;

/** Immutable projection of one temporary diagnosis image awaiting cleanup. */
public record DiagnosisImageCleanupTask(String objectKey, int attemptCount) {}
