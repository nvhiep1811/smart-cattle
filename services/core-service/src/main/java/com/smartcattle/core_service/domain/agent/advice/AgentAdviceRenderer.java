package com.smartcattle.core_service.domain.agent.advice;

import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.*;
import org.springframework.stereotype.Component;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Server owns warnings, values and fallbacks; a model cannot suppress them. */
@Component
public class AgentAdviceRenderer {
    public RenderedAdvice generated(AdviceRequest request, GeneratedAdvice advice) {
        boolean en = "en".equals(request.locale());
        List<String> paragraphs = new ArrayList<>();
        if ("diagnosis.history".equals(request.grounding().contextTool()) && !request.grounding().facts().isEmpty()) {
            // Valid image placeholders can still become medical claims in provider-owned prose.
            for (Fact fact : request.grounding().facts()) {
                if (advice.factIds().contains(fact.id())) paragraphs.add(imageFact(fact, en));
            }
        } else {
            paragraphs.addAll(advice.paragraphs());
            for (Fact fact : request.grounding().facts()) {
                String token = "{{" + fact.id() + "}}";
                String value = String.valueOf(fact.value()) + (fact.unit() == null ? "" : " " + fact.unit());
                paragraphs.replaceAll(p -> p.replace(token, value));
            }
        }
        for (GuidanceCode code : advice.guidanceCodes()) paragraphs.add(guidance(code, en));
        String content = String.join("\n\n", paragraphs) + "\n\n" + warnings(request);
        if (content.length() > 2000) return fallback(request);
        return rendered(request, Generation.GENERATED, content);
    }

    private static String imageFact(Fact fact, boolean en) {
        String label = switch (fact.field()) {
            case "predictedLabel" -> en ? "Preliminary image label" : "Nhãn ảnh sơ bộ";
            case "isHealthy" -> en ? "Image model isHealthy flag (not a health assessment)"
                    : "Cờ isHealthy của mô hình ảnh (không phải đánh giá sức khỏe)";
            case "confidence" -> en ? "Image model confidence (not a clinical probability)"
                    : "Độ tin cậy mô hình ảnh (không phải xác suất lâm sàng)";
            default -> (en ? "Recorded image field " : "Dữ liệu ảnh đã ghi nhận - ") + fact.label();
        };
        return label + ": " + String.valueOf(fact.value()) + (fact.unit() == null ? "" : " " + fact.unit()) + ".";
    }

    public RenderedAdvice fallback(AdviceRequest request) {
        boolean en = "en".equals(request.locale());
        StringBuilder content = new StringBuilder(en ? "Generated advice unavailable. Recorded facts only:"
                : "Chưa tạo được tư vấn. Chỉ hiển thị dữ liệu đã ghi nhận:");
        String warnings = warnings(request);
        if (request.grounding().facts().isEmpty()) content.append(en ? " no recorded data for this context." : " chưa có dữ liệu cho ngữ cảnh này.");
        for (Fact fact : request.grounding().facts()) {
            String line = "\n" + fact.label() + ": " + String.valueOf(fact.value()) + (fact.unit() == null ? "" : " " + fact.unit());
            if (content.length() + line.length() + warnings.length() + 2 > 2000) break;
            content.append(line);
        }
        content.append("\n\n").append(warnings);
        return rendered(request, Generation.FALLBACK, content.toString());
    }

    private static RenderedAdvice rendered(AdviceRequest request, Generation generation, String content) {
        Grounding c = request.grounding();
        Set<String> limitations = new LinkedHashSet<>(c.limitations());
        limitations.add("REFERENCE_ONLY");
        if (generation == Generation.FALLBACK) limitations.add("GENERATION_UNAVAILABLE");
        return new RenderedAdvice(content, new AdviceData(generation, c.contextStatus(), c.contextTool(), request.locale(),
                c.groundedAt(), c.facts(), c.truncated(), List.copyOf(limitations)), c.sources());
    }

    private static String warnings(AdviceRequest request) {
        boolean en = "en".equals(request.locale());
        String text = en ? "For reference only; recorded data may be incomplete or outdated. User statements are unverified. "
                + "This is not a diagnosis or prescription; consult a veterinarian about animal health."
                : "Chỉ tham khảo; dữ liệu có thể thiếu hoặc đã cũ. Lời kể của người dùng chưa được xác minh. "
                + "Không thay thế chẩn đoán, không kê thuốc; vấn đề sức khỏe cần tham khảo bác sĩ thú y.";
        var limits = request.grounding().limitations();
        if (limits.contains("VISION_PRELIMINARY")) text += en
                ? " Image labels are preliminary; confidence is not a clinical probability. HEALTHY does not guarantee health."
                : " Nhãn ảnh chỉ sơ bộ; confidence không phải xác suất lâm sàng. HEALTHY không bảo đảm bò khỏe.";
        if (limits.contains("VISION_NEEDS_REVIEW")) text += en ? " The image assessment requires review." : " Đánh giá ảnh cần được kiểm tra lại.";
        if (limits.contains("VISION_NOT_ASSESSED")) text += en ? " Legacy image quality has not been assessed." : " Chất lượng ảnh cũ chưa được đánh giá.";
        if (limits.contains("DATA_TRUNCATED")) text += en ? " Only a bounded subset of data is shown." : " Chỉ sử dụng một phần dữ liệu có giới hạn.";
        return text;
    }
    private static String guidance(GuidanceCode code, boolean en) {
        return switch (code) {
            case RECORD_OBSERVATIONS -> en ? "Record observations before drawing conclusions." : "Ghi nhận quan sát thực tế trước khi kết luận.";
            case REVIEW_DATA_COMPLETENESS -> en ? "Check that the recorded data is complete." : "Đối chiếu mức độ đầy đủ của dữ liệu.";
            case CONSULT_VETERINARIAN -> en ? "Consult a veterinarian for health concerns." : "Tham khảo bác sĩ thú y khi có lo ngại sức khỏe.";
            case VERIFY_IMAGE_LIMITATIONS -> en ? "Review the limitations of image analysis." : "Xem lại giới hạn của phân tích ảnh.";
        };
    }
}
