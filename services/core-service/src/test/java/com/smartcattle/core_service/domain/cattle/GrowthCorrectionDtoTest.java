package com.smartcattle.core_service.domain.cattle;

import jakarta.validation.Validation;
import com.smartcattle.core_service.domain.cattle.dto.GrowthCorrectionDtos.CorrectRequest;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GrowthCorrectionDtoTest {
    private final JsonMapper json = JsonMapper.builder().build();
    @Test void normalizesReasonAndAllowsExplicitNullNote() throws Exception {
        CorrectRequest request = json.readValue("""
                {"measuredAt":"2026-01-11T09:00:00","weightKg":230,"note":null,
                 "expectedVersion":0,"reason":"  Correct scale reading  "}
                """,CorrectRequest.class);
        assertThat(request.reason()).isEqualTo("Correct scale reading");
        try(var factory = Validation.buildDefaultValidatorFactory()) {
            assertThat(factory.getValidator().validate(request)).isEmpty();
        }
    }
    @Test void rejectsUnknownFieldsAndInvalidValueLimits() {
        Class<?> type = CorrectRequest.class;
        assertThrows(RuntimeException.class, () -> json.readValue("""
                {"measuredAt":"2026-01-11T09:00:00","weightKg":230,
                 "expectedVersion":0,"reason":"Correction","createdBy":"spoof"}
                """,type));
        try(var factory = Validation.buildDefaultValidatorFactory()) {
            for(String payload: List.of(
                    "{\"measuredAt\":\"2026-01-11T09:00:00\",\"weightKg\":0,\"expectedVersion\":0,\"reason\":\"Correction\"}",
                    "{\"measuredAt\":\"2026-01-11T09:00:00\",\"weightKg\":230,\"expectedVersion\":-1,\"reason\":\"Correction\"}",
                    "{\"measuredAt\":\"2026-01-11T09:00:00\",\"weightKg\":230,\"expectedVersion\":0,\"reason\":\"   \"}",
                    "{\"weightKg\":230,\"expectedVersion\":0,\"reason\":\"Correction\"}"))
                assertThat(factory.getValidator().validate(json.readValue(payload,type))).isNotEmpty();
        }
    }
}
