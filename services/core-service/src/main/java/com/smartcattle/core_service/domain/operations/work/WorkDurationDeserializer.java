package com.smartcattle.core_service.domain.operations.work;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;

/** Explicit minute counts are JSON integers, never coerced strings or rounded fractions. */
public final class WorkDurationDeserializer extends ValueDeserializer<Integer> {
    @Override
    public Integer deserialize(JsonParser parser, DeserializationContext context) {
        if (!parser.hasToken(JsonToken.VALUE_NUMBER_INT)) {
            return context.reportInputMismatch(Integer.class, "durationMinutes must be a JSON integer between 1 and 1440");
        }
        int value = parser.getIntValue();
        if (value < 1 || value > 1440) {
            return context.reportInputMismatch(Integer.class, "durationMinutes must be between 1 and 1440");
        }
        return value;
    }
}
