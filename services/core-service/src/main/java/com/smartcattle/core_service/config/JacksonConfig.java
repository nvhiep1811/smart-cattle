package com.smartcattle.core_service.config;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.deser.jdk.NumberDeserializers.BigDecimalDeserializer;
import tools.jackson.databind.module.SimpleModule;
import java.math.BigDecimal;

@Configuration
public class JacksonConfig {

    @Bean
    @Primary
    public ObjectMapper objectMapper() {
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        mapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        mapper.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        return mapper;
    }

    @Bean
    public JsonMapperBuilderCustomizer boundedNumericRequestBinding() {
        SimpleModule module = new SimpleModule("bounded-decimal-input");
        module.addDeserializer(BigDecimal.class, new BoundedBigDecimalDeserializer());
        return builder -> builder.addModule(module);
    }

    private static final class BoundedBigDecimalDeserializer extends BigDecimalDeserializer {
        @Override
        public BigDecimal deserialize(JsonParser parser, DeserializationContext context) {
            // Preserve short numeric strings, empty/null coercion and native JSON numbers, but apply
            // the parser's numeric-length budget BEFORE trim/regex/conversion of a string value.
            if (parser.hasToken(JsonToken.VALUE_STRING)) {
                parser.streamReadConstraints().validateFPLength(parser.getStringLength());
            }
            return super.deserialize(parser, context);
        }
    }
}
