package com.smartcattle.core_service.domain.operations.clinical;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.operations.shared.OperationsRepository.Table;

public enum ClinicalRecordKind {
    CARE("care-records", Table.CARE_RECORD), HEALTH("health-records", Table.HEALTH_RECORD),
    TREATMENT("treatment-records", Table.TREATMENT_RECORD), VACCINATION("vaccination-records", Table.VACCINATION_RECORD);
    private final String collection;
    private final Table auditType;
    ClinicalRecordKind(String collection, Table auditType) { this.collection=collection; this.auditType=auditType; }
    public String collection() { return collection; }
    public Table auditType() { return auditType; }
    public static ClinicalRecordKind fromCollection(String collection) {
        for (var kind : values()) if (kind.collection.equals(collection)) return kind;
        throw new AppException(ErrorCode.RESOURCE_NOT_FOUND);
    }
}
