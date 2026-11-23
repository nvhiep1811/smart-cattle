package com.smartcattle.core_service.domain.business_tool.api;

import java.util.UUID;

/** Content validation alone never confers execution privilege or replaces current-rights checks. */
public record ValidatedAction(BusinessActionCommand command, String targetKind,
        UUID targetId, Object preview, CattleActionPayloads.Basis executionBasis) {
    public ValidatedAction(BusinessActionCommand command, String targetKind, UUID targetId, Object preview) {
        this(command, targetKind, targetId, preview, null);
    }
}
