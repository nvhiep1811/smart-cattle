package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.domain.agent.AgentAdviceDtos.*;
import com.smartcattle.core_service.common.exception.AppException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
}
