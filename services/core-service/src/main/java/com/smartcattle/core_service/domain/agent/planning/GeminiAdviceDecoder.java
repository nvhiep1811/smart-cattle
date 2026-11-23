package com.smartcattle.core_service.domain.agent.planning;

import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.*;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import org.springframework.stereotype.Component;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Model text is untrusted expression, not authority, numeric facts or medical evidence. */
@Component
public class GeminiAdviceDecoder {
    private static final JsonMapper JSON = JsonMapper.builder(JsonFactory.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{(F(?:[1-9]|[12][0-9]|30))}}");
    private static final Pattern UNSAFE = Pattern.compile(
            "https?://|www\\.|mailto:|[<>`\\[\\]]|\\p{N}|\\b(?:inject|ivermectin|dosage|mg|ml|guaranteed|diagnosed|prescribe|cured)\\b"
                    + "|\\b(?:proves?|proof|confirms?|healthy|disease-free)\\b|free of disease|not sick|has no disease"
                    + "|chung minh|xac nhan|khoe manh|khong mac benh|chac chan|khang dinh|hoan toan khoe|khong bi benh|thuoc|ke don|phac do|dieu tri|"
                    + "i have (?:saved|created|updated|deleted)|da (?:luu|tao|cap nhat|xoa)|functioncall|toolcall");

    public GeneratedAdvice decode(String responseBody, Grounding context) {
        if (responseBody == null || responseBody.getBytes(StandardCharsets.UTF_8).length > 65536 || context == null) throw invalid();
        try {
            JsonNode root = JSON.readTree(responseBody);
            if (root == null || !root.isObject()) throw invalid();
            JsonNode candidates = root.path("candidates");
            if (!candidates.isArray() || candidates.size() != 1) throw invalid();
            JsonNode candidate = candidates.get(0);
            JsonNode parts = candidate.path("content").path("parts");
            if (!"STOP".equals(candidate.path("finishReason").asString()) || !parts.isArray() || parts.size() != 1
                    || !parts.get(0).isObject() || parts.get(0).size() != 1 || !parts.get(0).path("text").isString()) throw invalid();
            String text = parts.get(0).path("text").asString();
            return decodeContent(text, context);
        } catch (AppException exception) {
            throw exception;
        } catch (IllegalArgumentException | JacksonException exception) {
            throw invalid();
        }
    }

    public GeneratedAdvice decodeContent(String text, Grounding context) {
        if (text == null || context == null || text.length() > 4096) throw invalid();
        try {
            if (text.length() > 4096) throw invalid();
            JsonNode output = JSON.readTree(text);
            if (output == null || !output.isObject() || output.size() != 3
                    || !output.has("paragraphs") || !output.has("factIds") || !output.has("guidanceCodes")) throw invalid();
            List<String> paragraphs = strings(output.path("paragraphs"), 1, 3, 400);
            List<String> ids = strings(output.path("factIds"), 0, 10, 3);
            List<String> codes = strings(output.path("guidanceCodes"), 0, 3, 40);
            if (new HashSet<>(ids).size() != ids.size() || new HashSet<>(codes).size() != codes.size()) throw invalid();
            Set<String> supplied = new HashSet<>(); context.facts().forEach(f -> supplied.add(f.id()));
            if (!supplied.containsAll(ids) || (context.contextStatus() == ContextStatus.RECORDED && !context.facts().isEmpty() && ids.isEmpty())) throw invalid();
            List<GuidanceCode> guidance = codes.stream().map(GuidanceCode::valueOf).toList();
            if (!context.allowedGuidance().containsAll(guidance)) throw invalid();
            Set<String> used = new HashSet<>();
            for (String paragraph : paragraphs) {
                var matcher = PLACEHOLDER.matcher(paragraph);
                while (matcher.find()) { if (!ids.contains(matcher.group(1))) throw invalid(); used.add(matcher.group(1)); }
                String expression = PLACEHOLDER.matcher(paragraph).replaceAll("fact");
                if (expression.contains("{") || expression.contains("}") || UNSAFE.matcher(normalized(expression)).find()) throw invalid();
            }
            if (!used.equals(new HashSet<>(ids))) throw invalid();
            return new GeneratedAdvice(paragraphs, ids, guidance);
        } catch (AppException error) { throw error; }
        catch (IllegalArgumentException | JacksonException error) { throw invalid(); }
    }

    private static List<String> strings(JsonNode node, int min, int max, int maxLength) {
        if (!node.isArray() || node.size() < min || node.size() > max) throw invalid();
        List<String> result = new ArrayList<>();
        for (JsonNode value : node) {
            if (!value.isString()) throw invalid();
            String text = value.asString();
            if (text.isBlank() || text.length() > maxLength || text.chars().anyMatch(Character::isISOControl)) throw invalid();
            result.add(text);
        }
        return result;
    }
    private static String normalized(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT).replace('đ', 'd');
    }
    private static AppException invalid() { return new AppException(ErrorCode.SERVICE_UNAVAILABLE, "No safe generated advice"); }
}
