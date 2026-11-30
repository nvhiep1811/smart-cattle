package com.smartcattle.core_service.domain.business_tool.api;

/** Public data minimization shared by Agent and MCP; never replaces current authorization. */
public interface BusinessReadProjection {
    BusinessReadOperations.Result project(BusinessReadOperations.Result result);

    /** Role-aware minimization: strips owner-only financial fields (e.g. unitPrice) for non-owner members. */
    default BusinessReadOperations.Result project(BusinessReadOperations.Result result, boolean owner) {
        return project(result);
    }
}
