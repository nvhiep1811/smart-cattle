package com.smartcattle.core_service.domain.business_tool.api;

import java.util.List;
import java.util.UUID;

public interface BusinessReadOperations {
    Result read(UUID farmId, ToolQuery query);

    /** Existing explicit domain projections, not entities; MCP applies its narrower JSON projection separately. */
    record Result(String toolName, String reply, Object data, List<SourceRef> sources) {
        public Result(String toolName, String reply, Object data) { this(toolName, reply, data, List.of()); }
    }
}
