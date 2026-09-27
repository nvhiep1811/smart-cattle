package com.smartcattle.core_service.domain.agent;

/** Structured model output. None of these values grants authority. */
public record AgentIntent(String toolName, String cattleId, String search) { }
