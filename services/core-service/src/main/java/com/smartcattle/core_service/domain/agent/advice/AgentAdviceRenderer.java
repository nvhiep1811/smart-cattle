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
    private static final Pattern NEW_LOT = Pattern.compile(
            "\\b(?:lo (?:bo )?moi|new (?:cattle )?(?:lot|batch))\\b");
    private static final Pattern MONITOR = Pattern.compile(
            "\\b(?:theo doi|quan sat|kiem tra|monitor|track|check|watch)\\b");
    private static final Pattern FIRST_WEEK = Pattern.compile("\\b(?:tuan dau|first week|week one|week 1)\\b");
    private static final Pattern GAIN = Pattern.compile("\\b(?:tang trong|tang can|weight gain|growth)\\b");
    private static final Pattern INTAKE = Pattern.compile("\\b(?:luong an|thuc an|feed|intake)\\b");

    private static boolean firstWeekRecords(AdviceRequest request) {
        String prompt = FcrAdvice.normalize(request.prompt());
        return request.grounding().contextStatus() == ContextStatus.GENERAL
                && FIRST_WEEK.matcher(prompt).find() && MONITOR.matcher(prompt).find()
                && GAIN.matcher(prompt).find() && INTAKE.matcher(prompt).find();
    }
    private static final Pattern FCR = Pattern.compile("(?iu)\\bFCR\\b|feed conversion|hệ số chuyển (?:đổi|hóa) thức ăn");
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
        boolean fcr = FCR.matcher(request.prompt()).find();
        if (fcr && request.grounding().contextStatus() == ContextStatus.GENERAL
                && FcrAdvice.formulaQuestion(request.prompt())) {
            // Offered feed can exceed intake. Do not prepend contradictory provider arithmetic.
            return rendered(request, Generation.GENERATED, text("agent.advice.fcr.formula", locale) + "\n\n"
                    + text("agent.advice.fcr.inputs", locale) + "\n\n" + warnings(request, locale));
        }
        if (request.grounding().contextStatus() == ContextStatus.GENERAL && fcr
                && FcrAdvice.gainQuestion(request.prompt().replaceFirst("(?i)^FCR: ", ""))) {
            return rendered(request, Generation.GENERATED,
                    text("agent.advice.fcr.inputs", locale) + "\n\n" + warnings(request, locale));
        }
        if (firstWeekRecords(request)) {
            return rendered(request, Generation.GENERATED,
                    text("agent.advice.first-week", locale) + "\n\n" + warnings(request, locale));
        }
        if (fcr && request.grounding().facts().stream().anyMatch(f -> "reason".equals(f.field()))) {
            return rendered(request, Generation.GENERATED,
                    text("agent.advice.fcr.missing", locale) + "\n\n" + warnings(request, locale));
        }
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
        if (fcr) paragraphs.add(text("agent.advice.fcr.inputs", locale));
        for (GuidanceCode code : advice.guidanceCodes()) {
            // The mandatory footer already asks the worker to consult a veterinarian.
            if (code == GuidanceCode.CONSULT_VETERINARIAN) continue;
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
        return fallback(request, false);
    }

    RenderedAdvice fallback(AdviceRequest request, boolean rateLimited) {
        Locale locale = locale(request);
        boolean general = request.grounding().contextStatus() == ContextStatus.GENERAL;
        boolean fcr = FCR.matcher(request.prompt()).find();
        String prompt = FcrAdvice.normalize(request.prompt());
        String key = general ? "agent.advice.fallback.general" : "agent.advice.fallback.header";
        if (rateLimited) key = "agent.advice.provider.busy";
        else if (firstWeekRecords(request)) key = "agent.advice.first-week";
        else if (fcr) key = "agent.advice.fcr.fallback";
        else if (general && NEW_LOT.matcher(prompt).find() && MONITOR.matcher(prompt).find())
            key = "agent.advice.new-lot";
        StringBuilder content = new StringBuilder(text(key, locale));
        if (rateLimited && firstWeekRecords(request))
            content.append("\n\n").append(text("agent.advice.first-week", locale));
        if (fcr)
            content.append("\n\n").append(text("agent.advice.fcr.inputs", locale));
        String warnings = warnings(request, locale);
        if (!general && request.grounding().facts().isEmpty()) {
            content.append("\n\n").append(text("agent.advice.fallback.no-data", locale));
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
