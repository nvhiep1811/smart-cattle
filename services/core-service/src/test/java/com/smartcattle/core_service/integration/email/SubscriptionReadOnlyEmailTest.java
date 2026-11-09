package com.smartcattle.core_service.integration.email;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

class SubscriptionReadOnlyEmailTest {
    static Stream<Arguments> cases() {
        return Stream.of(EmailTemplate.SUBSCRIPTION_CANCELLATION_SCHEDULED,
                EmailTemplate.SUBSCRIPTION_LIFECYCLE_RESOLVED, EmailTemplate.SUBSCRIPTION_EXPIRY_REMINDER)
                .flatMap(template -> Stream.of("vi", "en").map(language -> Arguments.of(template, language)));
    }

    @ParameterizedTest @MethodSource("cases")
    void noFreeProofMustNotPromiseDefaultPlan(EmailTemplate template, String language) {
        EmailMessage mail = assertDoesNotThrow(() -> new EmailTemplateRenderer(Locale.forLanguageTag("vi")).render(request(template, language, "READ_ONLY")));
        String text = mail.body() + mail.htmlBody();
        assertThat(text).containsIgnoringCase("vi".equals(language) ? "chỉ đọc" : "read-only");
        assertThat(text).doesNotContain("đã chuyển về gói mặc định", "moved to the default plan");
    }

    @ParameterizedTest @MethodSource("cases")
    void freeProofPreservesDefaultPlanDisclosure(EmailTemplate template, String language) {
        EmailMessage mail = assertDoesNotThrow(() -> new EmailTemplateRenderer(Locale.forLanguageTag("vi")).render(request(template, language, "FREE")));
        assertThat(mail.body() + mail.htmlBody()).containsIgnoringCase("vi".equals(language) ? "gói mặc định" : "default plan");
    }

    private EmailTemplateRequest request(EmailTemplate template, String language, String nextState) {
        var variables = new HashMap<String, String>();
        variables.put("planName", "Fixture plan"); variables.put("nextAccessState", nextState);
        if (template == EmailTemplate.SUBSCRIPTION_EXPIRY_REMINDER) {
            variables.put("expiryAt", "2026-12-01T00:00:00Z"); variables.put("days", "7");
            if ("FREE".equals(nextState)) variables.put("downgradeAt", "2026-12-01T00:00:00Z");
        } else {
            variables.put("effectiveAt", "2026-12-01T00:00:00Z");
            if (template == EmailTemplate.SUBSCRIPTION_LIFECYCLE_RESOLVED) {
                variables.put("changeType", "CANCELLATION"); variables.put("status", "APPLIED");
            }
        }
        return new EmailTemplateRequest(template, "fixture@example.test", Locale.forLanguageTag(language), variables, Map.of(), null);
    }
}
