package com.smartcattle.core_service.domain.operations.work;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;

public final class WorkTimeVersionDeserializer extends ValueDeserializer<Long> {
    @Override
    public Long deserialize(JsonParser parser,DeserializationContext context) {
        if(!parser.hasToken(JsonToken.VALUE_NUMBER_INT))return context.reportInputMismatch(Long.class,"expectedTimePlanVersion must be a JSON integer");
        long value=parser.getLongValue();
        if(value<0)return context.reportInputMismatch(Long.class,"expectedTimePlanVersion must not be negative");
        return value;
    }
}
