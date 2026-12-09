package com.smartcattle.core_service.domain.subscription.dto;

import java.util.Map;

public class InvalidPlanFields extends RuntimeException {
    private final Map<String, String> fields;

    public InvalidPlanFields(String field, String message) {
        this(Map.of(field, message));
    }

    public InvalidPlanFields(Map<String, String> fields) {
        super("Invalid service plan fields");
        this.fields = Map.copyOf(fields);
    }

    public Map<String, String> fields() {
        return fields;
    }
}
