package com.smartcattle.core_service.domain.agent.advice;

import com.smartcattle.core_service.common.i18n.UiLocale;
import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.MessageSource;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/** Server owns warnings, values and fallbacks; a model cannot suppress them. */
@Component
public class AgentAdviceRenderer {
    private static final int MAX_CONTENT_LENGTH = 2000;
    // Count function words in provider prose only; Vietnamese names in substituted facts are valid in English.
    private static final Pattern VI_WORD = Pattern.compile("(?iU)\\b(?:việc|của|nên|và|giữ|sẽ|để|được|cần|hãy|bạn|giúp|trong|cho|với|trại|các)\\b");
    private static final Pattern EN_WORD = Pattern.compile("(?iU)\\b(?:the|your|with|should|can|you|keep|and|from|this|that|are|have)\\b");
    private static final MessageSource DEFAULT_BUNDLE = defaultBundle();

    private final MessageSource messages;

    public AgentAdviceRenderer() {
        this(DEFAULT_BUNDLE);
    }

    public AgentAdviceRenderer(MessageSource messages) {
        this.messages = Objects.requireNonNull(messages);
    }

    @Autowired
    public AgentAdviceRenderer(ObjectProvider<MessageSource> provider) {
        this(provider.getIfAvailable(() -> DEFAULT_BUNDLE));
    }

    public RenderedAdvice generated(AdviceRequest request, GeneratedAdvice advice) {
        Locale locale = locale(request);
        List<String> paragraphs = new ArrayList<>();
        if ("diagnosis.history".equals(request.grounding().contextTool()) && !request.grounding().facts().isEmpty()) {
            // Valid image placeholders can still become medical claims in provider-owned prose.
            for (Fact fact : request.grounding().facts()) {
                if (advice.factIds().contains(fact.id())) {
                    paragraphs.add(imageFact(fact, locale));
                }
            }
        } else {
            String prose = String.join(" ", advice.paragraphs());
            long vi = VI_WORD.matcher(prose).results().count();
            long en = EN_WORD.matcher(prose).results().count();
            if (("en".equals(locale.getLanguage()) && vi >= 3 && en == 0)
                    || ("vi".equals(locale.getLanguage()) && en >= 3 && vi == 0)) return fallback(request);
            paragraphs.addAll(advice.paragraphs());
            for (Fact fact : request.grounding().facts()) {
                String token = "{{" + fact.id() + "}}";
                String value = factValue(fact, locale);
                paragraphs.replaceAll(p -> p.replace(token, value));
            }
        }
        for (GuidanceCode code : advice.guidanceCodes()) {
            paragraphs.add(text("agent.advice.guidance." + code.name(), locale));
        }
        String content = String.join("\n\n", paragraphs) + "\n\n" + warnings(request, locale);
        if (content.length() > MAX_CONTENT_LENGTH) {
            return fallback(request);
        }
        return rendered(request, Generation.GENERATED, content);
    }

    private String factLabel(Fact fact, Locale locale) {
        return messages.getMessage("agent.fact." + fact.field(), null, fact.label(), locale);
    }

    private String factValue(Fact fact, Locale locale) {
        if (fact.value() == null) return "—";
        String value = String.valueOf(fact.value());
        String translated = messages.getMessage("agent.value." + value, null, value, locale);
        return translated + (fact.unit() == null ? "" : " " + fact.unit());
    }

    private String imageFact(Fact fact, Locale locale) {
        String label = switch (fact.field()) {
            case "predictedLabel" -> text("agent.advice.image.field.predictedLabel", locale);
            case "isHealthy" -> text("agent.advice.image.field.isHealthy", locale);
            case "confidence" -> text("agent.advice.image.field.confidence", locale);
            default -> factLabel(fact, locale);
        };
        return label + ": " + factValue(fact, locale) + ".";
    }

    public RenderedAdvice fallback(AdviceRequest request) {
        Locale locale = locale(request);
        boolean general = request.grounding().contextStatus() == ContextStatus.GENERAL;
        StringBuilder content = new StringBuilder(text(general
                ? "agent.advice.fallback.general" : "agent.advice.fallback.header", locale));
        String warnings = warnings(request, locale);
        if (!general && request.grounding().facts().isEmpty()) {
            content.append(' ').append(text("agent.advice.fallback.no-data", locale));
        }
        for (Fact fact : request.grounding().facts()) {
            String line = "\n" + factLabel(fact, locale) + ": " + factValue(fact, locale);
            if (content.length() + line.length() + warnings.length() + 2 > MAX_CONTENT_LENGTH) {
                break;
            }
            content.append(line);
        }
        content.append("\n\n").append(warnings);
        return rendered(request, Generation.FALLBACK, content.toString());
    }

    private static RenderedAdvice rendered(AdviceRequest request, Generation generation, String content) {
        Grounding c = request.grounding();
        Set<String> limitations = new LinkedHashSet<>(c.limitations());
        limitations.add("REFERENCE_ONLY");
        if (generation == Generation.FALLBACK) {
            limitations.add("GENERATION_UNAVAILABLE");
        }
        return new RenderedAdvice(content, new AdviceData(generation, c.contextStatus(), c.contextTool(), request.locale(),
                c.groundedAt(), c.facts(), c.truncated(), List.copyOf(limitations)), c.sources());
    }

    private String warnings(AdviceRequest request, Locale locale) {
        StringBuilder text = new StringBuilder(text("agent.advice.warning.base", locale));
        var limits = request.grounding().limitations();
        appendWarning(text, limits, "VISION_PRELIMINARY", locale);
        appendWarning(text, limits, "VISION_NEEDS_REVIEW", locale);
        appendWarning(text, limits, "VISION_NOT_ASSESSED", locale);
        appendWarning(text, limits, "DATA_TRUNCATED", locale);
        return text.toString();
    }

    private void appendWarning(StringBuilder text, List<String> limits, String limitation, Locale locale) {
        if (limits.contains(limitation)) {
            text.append(' ').append(text("agent.advice.warning." + limitation, locale));
        }
    }

    private String text(String key, Locale locale, Object... arguments) {
        String resolved = messages.getMessage(key, arguments, null, locale);
        return resolved != null ? resolved : DEFAULT_BUNDLE.getMessage(key, arguments, locale);
    }

    private static Locale locale(AdviceRequest request) {
        return UiLocale.bundleLocale(UiLocale.parseBcp47Tag(request.locale()).orElse(UiLocale.DEFAULT_FALLBACK));
    }

    private static MessageSource defaultBundle() {
        var source = new ResourceBundleMessageSource();
        source.setBasename("messages");
        source.setDefaultEncoding("UTF-8");
        source.setFallbackToSystemLocale(false);
        return source;
    }
}
