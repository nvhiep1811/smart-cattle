package com.smartcattle.core_service.domain.business_tool.dto;

import tools.jackson.databind.JsonNode;

/** Transparent HTTP binding marker: structured numbers must be exact before tree validation. */
public record StructuredProposalBody(JsonNode value) { }
