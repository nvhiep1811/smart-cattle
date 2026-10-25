package com.smartcattle.core_service.config;

import com.smartcattle.core_service.domain.business_tool.dto.StructuredProposalBody;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.mock.http.MockHttpInputMessage;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StructuredProposalHttpMessageConverterTest {
    private final JsonMapper ordinary = JsonMapper.builder().build();
    private final StructuredProposalHttpMessageConverter converter = new StructuredProposalHttpMessageConverter(ordinary);

    @Test void bindingPreservesOriginalNumberWithoutChangingOrdinaryTreeCoercion() throws Exception {
        String body = "{\"price\":100000000000000.01,\"optional\":null,\"count\":1}";
        var bound = converter.read(StructuredProposalBody.class, input(body)).value();
        assertThat(bound.path("price").decimalValue()).isEqualByComparingTo("100000000000000.01");
        assertThat(bound.path("count").isIntegralNumber()).isTrue();
        assertThat(bound.path("optional").isNull()).isTrue();
        assertThat(ordinary.readTree(body).path("price").isDouble()).isTrue();
    }

    @ParameterizedTest @ValueSource(strings = {"{", "{\"price\":}", "{} {}"})
    void malformedOrTrailingJsonRemainsAnUnreadableRequest(String body) {
        assertThatThrownBy(() -> converter.read(StructuredProposalBody.class, input(body)))
                .isInstanceOf(HttpMessageNotReadableException.class);
    }

    @Test void converterIsReadOnlyAndDoesNotCaptureOtherRequestTypes() {
        assertThat(converter.canRead(StructuredProposalBody.class, MediaType.APPLICATION_JSON)).isTrue();
        assertThat(converter.canRead(StructuredProposalBody.class, MediaType.parseMediaType("application/problem+json"))).isTrue();
        assertThat(converter.canRead(StructuredProposalBody.class, MediaType.TEXT_PLAIN)).isFalse();
        assertThat(converter.canRead(JsonNode.class, MediaType.APPLICATION_JSON)).isFalse();
        assertThat(converter.canWrite(StructuredProposalBody.class, MediaType.APPLICATION_JSON)).isFalse();
    }

    private MockHttpInputMessage input(String body) { return new MockHttpInputMessage(body.getBytes(StandardCharsets.UTF_8)); }
}
