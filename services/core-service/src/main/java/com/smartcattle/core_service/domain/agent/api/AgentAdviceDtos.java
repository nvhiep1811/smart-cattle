package com.smartcattle.core_service.domain.agent.api;

import com.smartcattle.core_service.common.i18n.UiLocale;
import com.smartcattle.core_service.domain.business_tool.api.SourceRef;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.Objects;

/** Grounded-advice contract. Validation is exercised before production wiring. */
public final class AgentAdviceDtos {
    private AgentAdviceDtos() { }
    public enum Generation { GENERATED, FALLBACK }
    public enum ContextStatus { GENERAL, RECORDED, NO_DATA }
    public enum GuidanceCode { RECORD_OBSERVATIONS, REVIEW_DATA_COMPLETENESS, CONSULT_VETERINARIAN, VERIFY_IMAGE_LIMITATIONS }
    public record Fact(String id, String field, String label, Object value, String unit, SourceRef source) {
        public Fact {
            if (id == null || !id.matches("F(?:[1-9]|[12][0-9]|30)") || field == null
                    || !field.matches("[A-Za-z][A-Za-z0-9.]{0,79}") || label == null || label.isBlank()
                    || label.length() > 80 || label.chars().anyMatch(Character::isISOControl)
                    || (unit != null && (unit.length() > 20 || unit.chars().anyMatch(Character::isISOControl)))) throw invalid();
            if (value != null && !(value instanceof String || value instanceof Boolean || value instanceof Number)) throw invalid();
            if (value instanceof String s && (s.length() > 160 || s.chars().anyMatch(Character::isISOControl))) throw invalid();
            if (value instanceof Number n && !Double.isFinite(n.doubleValue())) throw invalid();
            if (source != null && (source.resourceId() == null || source.resourceType() == null)) throw invalid();
        }
    }
    public record Grounding(ContextStatus contextStatus, String contextTool, Instant groundedAt,
            List<Fact> facts, List<SourceRef> sources, boolean truncated, List<String> limitations, Set<GuidanceCode> allowedGuidance) {
        public Grounding {
            Objects.requireNonNull(contextStatus);
            facts = List.copyOf(facts); sources = List.copyOf(sources); limitations = List.copyOf(limitations);
            allowedGuidance = Set.copyOf(allowedGuidance);
            if (facts.size() > 30 || sources.size() > 10 || limitations.size() > 10
                    || facts.stream().map(Fact::id).distinct().count() != facts.size()
                    || sources.stream().distinct().count() != sources.size()) throw invalid();
            for (Fact fact : facts) if (fact.source() != null && !sources.contains(fact.source())) throw invalid();
            if (contextStatus == ContextStatus.GENERAL
                    ? contextTool != null || groundedAt != null || !facts.isEmpty() || !sources.isEmpty()
                    : contextTool == null || groundedAt == null) throw invalid();
            if (contextStatus == ContextStatus.NO_DATA && (!facts.isEmpty() || !sources.isEmpty())) throw invalid();
        }
    }
    public record AdviceRequest(String prompt, String locale, Grounding grounding) {
        public AdviceRequest {
            if (prompt == null || prompt.isBlank() || prompt.length() > 2000 || prompt.indexOf('\0') >= 0) throw invalid();
            if (locale == null || locale.isBlank()) {
                locale = UiLocale.DEFAULT_FALLBACK.getLanguage();
            } else {
                locale = UiLocale.generationLanguage(UiLocale.parseBcp47Tag(locale).orElseThrow(AgentAdviceDtos::invalid));
            }
            Objects.requireNonNull(grounding);
        }
    }
    public record GeneratedAdvice(List<String> paragraphs, List<String> factIds, List<GuidanceCode> guidanceCodes) {
        public GeneratedAdvice {
            paragraphs = List.copyOf(paragraphs); factIds = List.copyOf(factIds); guidanceCodes = List.copyOf(guidanceCodes);
        }
    }
    public record AdviceData(Generation generation, ContextStatus contextStatus, String contextTool, String locale,
            Instant groundedAt, List<Fact> facts, boolean truncated, List<String> limitations) {
        public AdviceData { facts = List.copyOf(facts); limitations = List.copyOf(limitations); }
    }
    public record RenderedAdvice(String content, AdviceData data, List<SourceRef> sources) {
        public RenderedAdvice { sources = List.copyOf(sources); }
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("Invalid advice snapshot"); }
}
