package com.smartcattle.core_service.domain.reporting.export;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;

/** Detached DTO values only; never entities, repositories or lazy database streams. */
public record ReportExportTable(String title, Map<String, JsonNode> metadata, List<String> columns,
                               List<List<JsonNode>> rows) { }
