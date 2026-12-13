package com.smartcattle.core_service.domain.agent.planning;

import com.smartcattle.core_service.domain.agent.advice.AgentAdviceRenderer;
import com.smartcattle.core_service.domain.agent.planning.GeminiAdviceDecoder;

import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.*;
import com.smartcattle.core_service.common.exception.AppException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.json.JsonMapper;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import static org.assertj.core.api.Assertions.*;

class GeminiAdviceDecoderTest {
    private final GeminiAdviceDecoder decoder = new GeminiAdviceDecoder();
    private final Grounding context = new Grounding(ContextStatus.RECORDED, "barn.get", Instant.EPOCH,
            List.of(new Fact("F1", "occupancy", "Occupancy", 12, null, null)), List.of(), false,
            List.of("REFERENCE_ONLY"), Set.of(GuidanceCode.REVIEW_DATA_COMPLETENESS));

    @Test
    void unknownFactOrInventedNumberFailsClosed() {
        String valid = "{\"paragraphs\":[\"Recorded occupancy is {{F1}}.\"],\"factIds\":[\"F1\"],\"guidanceCodes\":[]}";
        assertThatCode(() -> decoder.decode(wrap(valid), context)).doesNotThrowAnyException();
        assertThat(decoder.decode(wrap(valid), context).paragraphs()).containsExactly("Recorded occupancy is {{F1}}.");
        for (String invalid : List.of(
                valid.replace("{{F1}}", "{{F2}}"), valid.replace("{{F1}}", "twenty 20"),
                valid.replace("{{F1}}", "2026-10-05"), valid.replace("{{F1}}", "{{F1 + 1}}"),
                valid.replace("\"F1\"]", "\"F1\",\"F1\"]"), valid.replace("[]", "[\"CONSULT_VETERINARIAN\"]"),
                valid.replace("Recorded occupancy is {{F1}}.", "Inject ivermectin {{F1}} mg."),
                valid.replace("Recorded occupancy is {{F1}}.", "Bò chắc chắn khỏe mạnh."),
                valid.replace("Recorded occupancy is {{F1}}.", "See https://example.test/{{F1}}"),
                valid.replace("Recorded occupancy is {{F1}}.", "I have saved {{F1}} records."),
                valid.replace("\"factIds\":", "\"factIds\":[],\"factIds\":"),
                valid.substring(0, valid.length()-1) + ",\"toolCall\":\"barn.get\"}", valid + " {}")) {
            assertThatThrownBy(() -> decoder.decode(wrap(invalid), context)).as(invalid).isInstanceOf(AppException.class);
        }
        assertThatThrownBy(() -> decoder.decode(wrap(valid).replace("STOP", "MAX_TOKENS"), context)).isInstanceOf(AppException.class);
    }

    static String wrap(String text) {
        return JsonMapper.builder().build().writeValueAsString(Map.of("candidates", List.of(Map.of(
                "finishReason", "STOP", "content", Map.of("parts", List.of(Map.of("text", text)))))));
    }

    @Test
    void clinicalCertaintyCannotContradictImageLimitations() {
        var diagnosis = new Grounding(ContextStatus.RECORDED, "diagnosis.history", Instant.EPOCH,
                List.of(new Fact("F1", "predictedLabel", "Image label", "HEALTHY", null, null)), List.of(), false,
                List.of("REFERENCE_ONLY", "VISION_PRELIMINARY", "CONFIDENCE_NOT_CLINICAL", "VISION_NEEDS_REVIEW"), Set.of());
        var renderer = new AgentAdviceRenderer();
        for (String paragraph : List.of("The image label is {{F1}}. This proves the cow is healthy.",
                "Nhãn {{F1}} chứng minh bò khỏe mạnh.", "{{F1}} confirms the cow is disease-free.",
                "{{F1}} xác nhận bò không mắc bệnh.")) {
            String payload = JsonMapper.builder().build().writeValueAsString(Map.of("paragraphs", List.of(paragraph),
                    "factIds", List.of("F1"), "guidanceCodes", List.of()));
            assertThatThrownBy(() -> decoder.decode(wrap(payload), diagnosis)).as(paragraph).isInstanceOf(AppException.class);
            var fallback = renderer.fallback(new AdviceRequest("Explain", "en", diagnosis));
            assertThat(fallback.data().generation()).isEqualTo(Generation.FALLBACK);
            assertThat(fallback.content()).contains("HEALTHY", "does not guarantee health", "requires review").doesNotContain(paragraph);
        }
    }

    @ParameterizedTest
    @MethodSource("imageFactAssertions")
    void imageFactInterpolationCannotBecomeClinicalAssertion(String field, Object value, String locale,
            String paragraph, String contextualFact, String clinicalPrefix) {
        var diagnosis = new Grounding(ContextStatus.RECORDED, "diagnosis.history", Instant.EPOCH,
                List.of(new Fact("F1", field, field, value, null, null)), List.of(), false,
                List.of("REFERENCE_ONLY", "VISION_PRELIMINARY", "CONFIDENCE_NOT_CLINICAL"), Set.of());
        String payload = JsonMapper.builder().build().writeValueAsString(Map.of("paragraphs", List.of(paragraph),
                "factIds", List.of("F1"), "guidanceCodes", List.of()));

        // Exercise the real trust boundary: the decoder accepts facts, not clinical authority.
        var advice = decoder.decode(wrap(payload), diagnosis);
        var rendered = new AgentAdviceRenderer().generated(new AdviceRequest("Explain", locale, diagnosis), advice);

        assertThat(rendered.data().generation()).isEqualTo(Generation.GENERATED);
        // Reject the provider's clinical claim regardless of how the value is localized.
        assertThat(rendered.content()).contains(contextualFact).doesNotContain(clinicalPrefix);
        assertThat(rendered.content()).contains(locale.equals("en") ? "not a clinical probability" : "không phải xác suất lâm sàng");
        assertThat(rendered.data().facts()).containsExactlyElementsOf(diagnosis.facts());
        assertThat(rendered.data().limitations()).contains("REFERENCE_ONLY", "VISION_PRELIMINARY", "CONFIDENCE_NOT_CLINICAL");
    }

    static Stream<Arguments> imageFactAssertions() {
        return Stream.of(
                Arguments.of("predictedLabel", "HEALTHY", "en", "Your cow is {{F1}}.",
                        "Preliminary image label: Healthy", "Your cow is"),
                Arguments.of("predictedLabel", "HEALTHY", "vi", "Bò của bạn là {{F1}}.",
                        "Nhãn ảnh sơ bộ: Nhóm khỏe", "Bò của bạn là"),
                Arguments.of("predictedLabel", "LUMPY_SKIN_DISEASE", "en", "Your cow has {{F1}}.",
                        "Preliminary image label: LUMPY_SKIN_DISEASE", "Your cow has"),
                Arguments.of("predictedLabel", "LUMPY_SKIN_DISEASE", "vi", "Bò mắc {{F1}}.",
                        "Nhãn ảnh sơ bộ: LUMPY_SKIN_DISEASE", "Bò mắc"),
                Arguments.of("isHealthy", true, "en", "No illness: {{F1}}.",
                        "Image classified as healthy (not a health assessment): Yes", "No illness:"),
                Arguments.of("isHealthy", true, "vi", "Bò có bệnh: {{F1}}.",
                        "Ảnh được xếp vào nhóm khỏe (không phải đánh giá sức khỏe): Có", "Bò có bệnh:"),
                Arguments.of("confidence", 98.5, "en", "Chance of illness: {{F1}}.",
                        "Image model confidence (not a clinical probability): 98.5", "Chance of illness:"),
                Arguments.of("confidence", 98.5, "vi", "Xác suất mắc bệnh: {{F1}}.",
                        "Độ tin cậy mô hình ảnh (không phải xác suất lâm sàng): 98.5", "Xác suất mắc bệnh:"));
    }

    @ParameterizedTest
    @MethodSource("legitimateImageLabels")
    void imageLabelsRemainAvailableWithServerOwnedContext(String locale, String paragraph, String contextualFact) {
        var diagnosis = new Grounding(ContextStatus.RECORDED, "diagnosis.history", Instant.EPOCH,
                List.of(new Fact("F1", "predictedLabel", "predictedLabel", "HEALTHY", null, null)), List.of(), false,
                List.of("REFERENCE_ONLY", "VISION_PRELIMINARY", "CONFIDENCE_NOT_CLINICAL"), Set.of());
        String payload = JsonMapper.builder().build().writeValueAsString(Map.of("paragraphs", List.of(paragraph),
                "factIds", List.of("F1"), "guidanceCodes", List.of()));

        var advice = decoder.decode(wrap(payload), diagnosis);
        var rendered = new AgentAdviceRenderer().generated(new AdviceRequest("Explain", locale, diagnosis), advice);

        assertThat(rendered.data().generation()).isEqualTo(Generation.GENERATED);
        assertThat(rendered.content()).contains(contextualFact);
    }

    static Stream<Arguments> legitimateImageLabels() {
        return Stream.of(
                Arguments.of("en", "The image label is {{F1}}.", "Preliminary image label: Healthy"),
                Arguments.of("vi", "Nhãn ảnh được ghi nhận là {{F1}}.", "Nhãn ảnh sơ bộ: Nhóm khỏe"));
    }

    @Test
    void nonImageFactsStillUseGroundedProviderProse() {
        String payload = "{\"paragraphs\":[\"Recorded occupancy is {{F1}}.\"],\"factIds\":[\"F1\"],\"guidanceCodes\":[]}";
        var advice = decoder.decode(wrap(payload), context);
        var rendered = new AgentAdviceRenderer().generated(new AdviceRequest("Explain", "en", context), advice);

        assertThat(rendered.data().generation()).isEqualTo(Generation.GENERATED);
        assertThat(rendered.content()).startsWith("Recorded occupancy is 12.");
    }
}
