package com.smartcattle.core_service.domain.operations.clinical;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;

public final class ClinicalVersionDeserializer extends ValueDeserializer<Long> {
    @Override public Long deserialize(JsonParser parser, DeserializationContext context) {
        if (!parser.hasToken(JsonToken.VALUE_NUMBER_INT))
            return context.reportInputMismatch(Long.class, "expectedVersion must be a JSON integer");
        long value = parser.getLongValue();
        if (value < 0) return context.reportInputMismatch(Long.class, "expectedVersion must not be negative");
        return value;
    }
}
