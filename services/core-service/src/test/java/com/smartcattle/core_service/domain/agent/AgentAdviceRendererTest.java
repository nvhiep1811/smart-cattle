package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.domain.agent.advice.AgentAdviceRenderer;

import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.*;
import com.smartcattle.core_service.domain.business_tool.api.SourceRef;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

class AgentAdviceRendererTest {
    private final AgentAdviceRenderer renderer = new AgentAdviceRenderer();

    @Test
    void fallbackExplainsThatFcrGuidanceIsGeneralRatherThanReportingTotalFailure() {
        var context = new Grounding(ContextStatus.GENERAL, null, null, List.of(), List.of(),
                false, List.of("REFERENCE_ONLY"), Set.of());
        var vi = renderer.fallback(new AdviceRequest("FCR là gì?", "vi", context));
        assertThat(vi.data().generation()).isEqualTo(Generation.FALLBACK);
        assertThat(vi.content()).containsIgnoringCase("hướng dẫn chung").contains("không dương")
                .doesNotContain("Chưa tạo được tư vấn");
        var en = renderer.fallback(new AdviceRequest("Explain FCR", "en", context));
        assertThat(en.data().generation()).isEqualTo(Generation.FALLBACK);
        assertThat(en.content()).containsIgnoringCase("general guidance").contains("negative")
                .doesNotContain("Generated advice unavailable");
        var missing = new Grounding(ContextStatus.NO_DATA, "fcr.summary", Instant.EPOCH,
                List.of(), List.of(), false, List.of("REFERENCE_ONLY", "NO_RECORDED_DATA"), Set.of());
        var scoped = renderer.fallback(new AdviceRequest("FCR của lô A", "vi", missing));
        assertThat(scoped.data().contextStatus()).isEqualTo(ContextStatus.NO_DATA);
        assertThat(scoped.content()).containsIgnoringCase("hướng dẫn chung").contains("\n\nChưa có dữ liệu")
                .doesNotContain("Chưa tạo được tư vấn");
        assertThat(renderer.fallback(new AdviceRequest("FCR for lot A", "en", missing)).content())
                .contains("\n\nNo recorded data").doesNotContain("Generated advice unavailable");
    }

    @Test
    void failedGeneralAdviceSuggestsRetryRatherThanClaimingRecordsAreMissing() {
        var context = new Grounding(ContextStatus.GENERAL, null, null, List.of(), List.of(),
                false, List.of("REFERENCE_ONLY"), Set.of());
        assertThat(renderer.fallback(new AdviceRequest("Help", "en", context)).content())
                .containsIgnoringCase("try again").doesNotContain("no recorded data");
        assertThat(renderer.fallback(new AdviceRequest("Tư vấn", "vi", context)).content())
                .contains("thử lại").doesNotContain("chưa có dữ liệu");
    }

    @Test
    void wrongLanguageAdviceDoesNotReachTheUserAsGeneratedText() {
        var context = new Grounding(ContextStatus.GENERAL, null, null, List.of(), List.of(),
                false, List.of("REFERENCE_ONLY"), Set.of());
        var result = renderer.generated(new AdviceRequest("Clean the trough", "en", context),
                new GeneratedAdvice(List.of("Việc giữ máng nước sạch sẽ giúp đàn bò."), List.of(), List.of()));
        assertThat(result.data().generation()).isEqualTo(Generation.FALLBACK);
        assertThat(result.content()).doesNotContain("máng nước");
    }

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
                assertThat(rendered.content()).hasSizeLessThanOrEqualTo(2000)
                        .contains(locale.equals("vi") ? "Nhãn ảnh sơ bộ: Nhóm khỏe" : "Preliminary image label: Healthy");
                assertThat(rendered.content()).contains(locale.equals("vi") ? "lâm sàng" : "clinical");
                assertThat(rendered.content()).contains(locale.equals("vi") ? "thú y" : "veterinarian");
                assertThat(rendered.data().limitations()).contains(warning);
            }
        }
    }

    @Test
    void allImageFactsStayInServerContextWithoutDetachedProviderClaims() {
        var source = new SourceRef("DIAGNOSIS_RECORD", UUID.randomUUID());
        var facts = List.of(
                new Fact("F1", "assessmentStatus", "assessmentStatus", "NEEDS_REVIEW", null, source),
                new Fact("F2", "policyVersion", "policyVersion", "policy-v1", null, source),
                new Fact("F3", "warningCode", "warningCode", "LOW_CONFIDENCE", null, source),
                new Fact("F4", "analyzedAt", "analyzedAt", "2026-10-09T00:00:00Z", null, source),
                new Fact("F5", "predictedLabel", "predictedLabel", "HEALTHY", null, source),
                new Fact("F6", "confidence", "confidence", 98.5, null, source),
                new Fact("F7", "isHealthy", "isHealthy", true, null, source),
                new Fact("F8", "preliminary", "preliminary", true, null, source));
        var context = new Grounding(ContextStatus.RECORDED, "diagnosis.history", Instant.EPOCH, facts,
                List.of(source), false, List.of("REFERENCE_ONLY", "VISION_PRELIMINARY", "CONFIDENCE_NOT_CLINICAL", "VISION_NEEDS_REVIEW"),
                Set.of(GuidanceCode.CONSULT_VETERINARIAN));
        var advice = new GeneratedAdvice(List.of(
                "The final condition is {{F1}} {{F2}} {{F3}} {{F4}} {{F5}} {{F6}} {{F7}} {{F8}}.",
                "No need for a clinical visit."), facts.stream().map(Fact::id).toList(), List.of(GuidanceCode.CONSULT_VETERINARIAN));

        var rendered = renderer.generated(new AdviceRequest("Explain", "en", context), advice);

        assertThat(rendered.data().generation()).isEqualTo(Generation.GENERATED);
        assertThat(rendered.content()).hasSizeLessThanOrEqualTo(2000)
                .contains("Assessment status: Needs review", "Assessment policy version: policy-v1",
                        "Warning: Low confidence", "Analyzed at: 2026-10-09T00:00:00Z",
                        "Preliminary image label: Healthy", "Image model confidence (not a clinical probability): 98.5",
                        "Image classified as healthy (not a health assessment): Yes", "Preliminary result: Yes",
                        "Consult a veterinarian", "requires review")
                .doesNotContain("The final condition is", "No need for a clinical visit", "{{");
        assertThat(rendered.data().facts()).containsExactlyElementsOf(facts);
        assertThat(rendered.sources()).containsExactly(source);
        assertThat(rendered.data().limitations()).contains("VISION_NEEDS_REVIEW", "CONFIDENCE_NOT_CLINICAL");
        var vi = new AdviceRequest("Giải thích", "vi", context);
        for (var response : List.of(renderer.generated(vi, advice), renderer.fallback(vi))) {
            assertThat(response.content()).contains("Tình trạng đánh giá: Cần kiểm tra lại",
                    "Cảnh báo: Độ tin cậy thấp", "thú y", "lâm sàng")
                    .doesNotContain("assessmentStatus", "NEEDS_REVIEW", "isHealthy", "LOW_CONFIDENCE");
            assertThat(response.data().facts()).containsExactlyElementsOf(facts);
        }
    }

    @Test
    void emptyImageHistoryKeepsNoDataExplanation() {
        var context = new Grounding(ContextStatus.NO_DATA, "diagnosis.history", Instant.EPOCH,
                List.of(), List.of(), false, List.of("REFERENCE_ONLY", "VISION_PRELIMINARY", "CONFIDENCE_NOT_CLINICAL", "NO_RECORDED_DATA"), Set.of());
        var rendered = renderer.generated(new AdviceRequest("Explain", "en", context),
                new GeneratedAdvice(List.of("No recorded image data is available."), List.of(), List.of()));

        assertThat(rendered.data().generation()).isEqualTo(Generation.GENERATED);
        assertThat(rendered.data().contextStatus()).isEqualTo(ContextStatus.NO_DATA);
        assertThat(rendered.content()).startsWith("No recorded image data is available.").contains("not a clinical probability");
        assertThat(rendered.data().facts()).isEmpty();
    }

    @Test
    void unsupportedValidLocaleFallsBackDeterministicallyToEnglishAndMalformedLocaleIsRejected() {
        var context = new Grounding(ContextStatus.GENERAL, null, null, List.of(), List.of(), false,
                List.of("REFERENCE_ONLY", "USER_INPUT_UNVERIFIED"), Set.of(GuidanceCode.RECORD_OBSERVATIONS));

        var frenchFallback = renderer.fallback(new AdviceRequest("Explain", "fr-FR", context));
        assertThat(frenchFallback.data().locale()).isEqualTo("en");
        assertThat(frenchFallback.content())
                .contains("Generated advice unavailable.", "For reference only", "not a diagnosis");

        var vietnameseRegional = renderer.fallback(new AdviceRequest("Explain", "vi-VN", context));
        assertThat(vietnameseRegional.data().locale()).isEqualTo("vi");
        assertThat(vietnameseRegional.content())
                .contains("Chưa tạo được tư vấn.", "Chỉ tham khảo");

        assertThatThrownBy(() -> new AdviceRequest("Explain", "not a valid tag!", context))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
