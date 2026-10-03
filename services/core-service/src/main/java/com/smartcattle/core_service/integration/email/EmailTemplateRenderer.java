package com.smartcattle.core_service.integration.email;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class EmailTemplateRenderer {
    private static final Pattern PLACEHOLDER = Pattern.compile("%\\{([^}]+)}");
    private final Locale defaultLocale;

    public EmailTemplateRenderer(Locale defaultLocale) {
        this.defaultLocale = defaultLocale != null && "en".equals(defaultLocale.getLanguage())
                ? Locale.ENGLISH : Locale.forLanguageTag("vi");
    }

    public EmailMessage render(EmailTemplateRequest request) {
        if (request == null || request.template() == null || request.recipient() == null
                || !request.recipient().matches("^[^\\s@,;]+@[^\\s@,;]+\\.[^\\s@,;]+$")) {
            throw new IllegalArgumentException("Invalid email request");
        }
        TemplateSpec spec = specification(request.template());
        validateVariables(request.variables(), spec.plainRequired(), spec.plainOptional());
        validateVariables(request.secretVariables(), spec.secretRequired(), spec.secretOptional());
        Locale locale = request.locale() == null ? defaultLocale : request.locale();
        boolean english = "en".equals(locale.getLanguage()) ||
                (!"vi".equals(locale.getLanguage()) && "en".equals(defaultLocale.getLanguage()));
        String subject = english ? spec.subjectEn() : spec.subjectVi();
        String body = english ? spec.bodyEn() : spec.bodyVi();
        Matcher placeholders = PLACEHOLDER.matcher(body);
        StringBuilder rendered = new StringBuilder();
        while (placeholders.find()) {
            String key = placeholders.group(1);
            String value = request.variables().get(key);
            if (value == null) value = request.secretVariables().get(key);
            if (value == null && (spec.plainOptional().contains(key) || spec.secretOptional().contains(key))) {
                value = "";
            }
            if (value == null) throw new IllegalArgumentException("Unresolved email variable");
            placeholders.appendReplacement(rendered, Matcher.quoteReplacement(value));
        }
        placeholders.appendTail(rendered);
        return new EmailMessage(request.recipient(), subject, rendered.toString());
    }

    private void validateVariables(Map<String, String> variables, Set<String> required, Set<String> optional) {
        if (!variables.keySet().containsAll(required)) throw new IllegalArgumentException("Missing email variable");
        for (Map.Entry<String, String> entry : variables.entrySet()) {
            if ((!required.contains(entry.getKey()) && !optional.contains(entry.getKey()))
                    || entry.getValue() == null || entry.getValue().length() > 2048) {
                throw new IllegalArgumentException("Invalid email variable");
            }
        }
    }

    private TemplateSpec specification(EmailTemplate template) {
        return switch (template) {
            case VACCINATION_REVIEW_NOTICE -> spec(Set.of("sessionId"), Set.of(), Set.of(), Set.of(),
                    "SmartCattle - Đợt tiêm cần kiểm tra", "SmartCattle - Vaccination review needed",
                    "Đợt tiêm %{sessionId} cần kiểm tra. Mở SmartCattle để xem vật tư và kết quả xác nhận.",
                    "Vaccination session %{sessionId} needs review. Open SmartCattle to check materials and confirmation results.");
            case PASSWORD_RESET -> spec(Set.of(), Set.of(), Set.of("token"), Set.of("actionUrl"),
                    "SmartCattle - Đặt lại mật khẩu", "SmartCattle - Reset password",
                    "Dùng mã một lần sau để đặt lại mật khẩu: %{token}\nLiên kết: %{actionUrl}\nNếu bạn không yêu cầu, hãy bỏ qua email này.",
                    "Use this one-time token to reset your password: %{token}\nLink: %{actionUrl}\nIf you did not request this, ignore this email.");
            case PASSWORD_RESET_NOTICE -> spec(Set.of("supportUrl"), Set.of(), Set.of(), Set.of(),
                    "SmartCattle - Mật khẩu đã được đặt lại", "SmartCattle - Password reset completed",
                    "Mật khẩu tài khoản đã được đặt lại. Nếu không phải bạn, hãy liên hệ hỗ trợ: %{supportUrl}",
                    "Your account password was reset. If this was not you, contact support: %{supportUrl}");
            case FARM_EMAIL_VERIFICATION -> spec(Set.of(), Set.of(), Set.of("actionUrl"), Set.of(),
                    "SmartCattle - Xác minh email", "SmartCattle - Verify your email",
                    "Xác minh email để hoàn tất đăng ký trang trại trong 24 giờ: %{actionUrl}",
                    "Verify your email to complete farm registration within 24 hours: %{actionUrl}");
            case SECURITY_EVENT_NOTICE -> spec(Set.of("event", "supportUrl"), Set.of(), Set.of(), Set.of(),
                    "SmartCattle - Thay đổi bảo mật", "SmartCattle - Security change",
                    "Tài khoản có thay đổi bảo mật: %{event}. Nếu không phải bạn: %{supportUrl}",
                    "Your account has a security change: %{event}. If this was not you: %{supportUrl}");
            case WORKER_INVITATION -> spec(Set.of("farmName"), Set.of(), Set.of("actionUrl"), Set.of(),
                    "SmartCattle - Lời mời tham gia trang trại", "SmartCattle - Farm invitation",
                    "Bạn được mời tham gia %{farmName}. Tạo mật khẩu trong 24 giờ: %{actionUrl}",
                    "You are invited to %{farmName}. Set your password within 24 hours: %{actionUrl}");
            case PAYMENT_RECEIPT -> spec(Set.of("planName", "amount", "currency", "reference", "appliedAt"),
                    Set.of("effectiveAt"), Set.of(), Set.of(),
                    "SmartCattle - Xác nhận thanh toán", "SmartCattle - Payment receipt",
                    "Thanh toán gói %{planName}: %{amount} %{currency}. Mã: %{reference}. Ghi nhận: %{appliedAt}. Hiệu lực: %{effectiveAt}.",
                    "Payment for %{planName}: %{amount} %{currency}. Reference: %{reference}. Applied: %{appliedAt}. Effective: %{effectiveAt}.");
            case SUBSCRIPTION_CANCELLATION_SCHEDULED -> spec(Set.of("planName", "effectiveAt"), Set.of(), Set.of(), Set.of(),
                    "SmartCattle - Lịch hủy gói", "SmartCattle - Plan cancellation scheduled",
                    "Gói %{planName} vẫn sử dụng đến %{effectiveAt}, sau đó chuyển về gói mặc định. Không hoàn tiền hoặc tự động thu phí.",
                    "Your %{planName} plan remains active until %{effectiveAt}, then moves to the default plan. No refund or automatic charge.");
            case SUBSCRIPTION_LIFECYCLE_RESOLVED -> spec(Set.of("status", "planName", "effectiveAt"), Set.of(), Set.of(), Set.of(),
                    "SmartCattle - Cập nhật gói dịch vụ", "SmartCattle - Subscription update",
                    "Thay đổi gói %{planName}: %{status}. Ngày hiệu lực: %{effectiveAt}. Không có khoản thu tự động.",
                    "Plan %{planName} change: %{status}. Effective: %{effectiveAt}. No automatic charge.");
            case SUBSCRIPTION_EXPIRY_REMINDER -> spec(Set.of("planName", "expiryAt", "days"), Set.of("downgradeAt"), Set.of(), Set.of(),
                    "SmartCattle - Gói dịch vụ sắp hết hạn", "SmartCattle - Plan expiry reminder",
                    "Gói %{planName} sẽ hết hạn trong vòng %{days} ngày, vào %{expiryAt}. Ngày chuyển về gói mặc định (nếu đã hủy): %{downgradeAt}. Không tự động thu phí.",
                    "Your %{planName} plan expires within %{days} days, at %{expiryAt}. Default-plan date if canceled: %{downgradeAt}. No automatic charge.");
            case SUPPORT_TICKET_RECEIPT -> spec(Set.of("ticketId", "ticketUrl"), Set.of(), Set.of(), Set.of(),
                    "SmartCattle - Đã nhận yêu cầu hỗ trợ", "SmartCattle - Support request received",
                    "Đã nhận yêu cầu %{ticketId}. Theo dõi tại: %{ticketUrl}",
                    "We received ticket %{ticketId}. Track it at: %{ticketUrl}");
            case SUPPORT_TICKET_PLATFORM_NOTICE -> spec(Set.of("ticketId", "ticketUrl"), Set.of(), Set.of(), Set.of(),
                    "SmartCattle - Yêu cầu hỗ trợ mới", "SmartCattle - New support request",
                    "Có yêu cầu hỗ trợ mới %{ticketId}: %{ticketUrl}",
                    "New support ticket %{ticketId}: %{ticketUrl}");
            case SUPPORT_TICKET_UPDATE -> spec(Set.of("ticketId", "status", "ticketUrl"), Set.of(), Set.of(), Set.of(),
                    "SmartCattle - Cập nhật yêu cầu hỗ trợ", "SmartCattle - Support request update",
                    "Yêu cầu %{ticketId} có cập nhật: %{status}. Xem tại: %{ticketUrl}",
                    "Ticket %{ticketId} has an update: %{status}. View it at: %{ticketUrl}");
        };
    }

    private TemplateSpec spec(Set<String> plainRequired, Set<String> plainOptional,
                              Set<String> secretRequired, Set<String> secretOptional,
                              String subjectVi, String subjectEn, String bodyVi, String bodyEn) {
        return new TemplateSpec(plainRequired, plainOptional, secretRequired, secretOptional,
                subjectVi, subjectEn, bodyVi, bodyEn);
    }

    private record TemplateSpec(Set<String> plainRequired, Set<String> plainOptional,
                                Set<String> secretRequired, Set<String> secretOptional,
                                String subjectVi, String subjectEn, String bodyVi, String bodyEn) {
    }
}
