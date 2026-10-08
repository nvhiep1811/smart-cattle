package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.domain.agent.AgentAdviceDtos.*;
import com.smartcattle.core_service.domain.agent.AgentDtos.SourceRef;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

class AgentAdviceRendererTest {
    private final AgentAdviceRenderer renderer = new AgentAdviceRenderer();

    @Test
    void rendererReservesFullDisclaimer() {
        SourceRef source = new SourceRef("BARN", UUID.randomUUID());
        var fact = new Fact("F1", "status", "Status", "A".repeat(160), null, source);
        var context = new Grounding(ContextStatus.RECORDED, "barn.get", Instant.EPOCH, List.of(fact), List.of(source),
                false, List.of("REFERENCE_ONLY", "USER_INPUT_UNVERIFIED"), Set.of());
        var request = new AdviceRequest("Help", "en", context);
        var generated = new GeneratedAdvice(List.of("{{F1}} ".repeat(40)), List.of("F1"), List.of());
        var rendered = renderer.generated(request, generated);
        assertThat(rendered.content()).hasSizeLessThanOrEqualTo(2000).contains("reference", "veterinarian");
        assertThat(rendered.data().generation()).isEqualTo(Generation.FALLBACK);
        assertThat(rendered.data().limitations()).contains("REFERENCE_ONLY", "GENERATION_UNAVAILABLE");
        assertThat(rendered.data().facts()).containsExactly(fact);
        assertThat(rendered.sources()).containsExactly(source);
    }

    @Test
    void healthyNeedsReviewAndLegacyAssessmentRemainNonClinical() {
        for (String warning : List.of("VISION_NEEDS_REVIEW", "VISION_NOT_ASSESSED")) {
            var context = new Grounding(ContextStatus.RECORDED, "diagnosis.history", Instant.EPOCH,
                    List.of(new Fact("F1", "predictedLabel", "Image label", "HEALTHY", null, null)), List.of(), false,
                    List.of("REFERENCE_ONLY", "VISION_PRELIMINARY", "CONFIDENCE_NOT_CLINICAL", warning), Set.of());
            for (String locale : List.of("vi", "en")) {
                var request = new AdviceRequest("Explain", locale, context);
                var rendered = renderer.generated(request, new GeneratedAdvice(List.of("{{F1}}"), List.of("F1"), List.of()));
                assertThat(rendered.content()).hasSizeLessThanOrEqualTo(2000).contains("HEALTHY");
                assertThat(rendered.content()).contains(locale.equals("vi") ? "lâm sàng" : "clinical");
                assertThat(rendered.content()).contains(locale.equals("vi") ? "thú y" : "veterinarian");
                assertThat(rendered.data().limitations()).contains(warning);
            }
        }
    }
}
