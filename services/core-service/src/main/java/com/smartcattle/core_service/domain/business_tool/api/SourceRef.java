package com.smartcattle.core_service.domain.business_tool.api;

import java.util.UUID;

/** References identify the records that a fresh visibility check must revalidate. */
public record SourceRef(String resourceType, UUID resourceId) { }
