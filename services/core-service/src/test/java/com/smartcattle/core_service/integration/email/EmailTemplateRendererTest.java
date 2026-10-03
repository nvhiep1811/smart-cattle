package com.smartcattle.core_service.integration.email;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EmailTemplateRendererTest {
    private final EmailTemplateRenderer renderer = new EmailTemplateRenderer(Locale.forLanguageTag("vi"));

    @Test
    void paymentPlanNamesAreLiteralAndNeverExpandOtherPlaceholders() {
        String planName = "Premium %{literal} %{reference} $1 \\ plan";
        Map<String, String> variables = Map.of("planName", planName, "amount", "100000",
                "currency", "VND", "reference", "provider-ref", "appliedAt", "2026-09-30",
                "effectiveAt", "2026-09-30");
        for (Locale locale : new Locale[]{Locale.ENGLISH, Locale.forLanguageTag("vi")}) {
            EmailMessage message = renderer.render(new EmailTemplateRequest(EmailTemplate.PAYMENT_RECEIPT,
                    "owner@example.test", locale, variables, Map.of(), null));
            assertThat(message.body()).contains(planName, "provider-ref");
        }
    }

    @Test
    void verificationEmailUsesVietnameseByDefaultAndKeepsTheSecretLink() {
        EmailMessage message = renderer.render(new EmailTemplateRequest(
                EmailTemplate.FARM_EMAIL_VERIFICATION, "owner@example.test", Locale.forLanguageTag("vi"),
                Map.of(), Map.of("actionUrl", "https://smartcattle.test/verify#token=abc"), null));

        assertThat(message.subject()).containsIgnoringCase("xác minh");
        assertThat(message.body()).contains("https://smartcattle.test/verify#token=abc");
        assertThat(message.body()).doesNotContain("<a ");
        assertThat(message.toString()).doesNotContain("token=abc");
    }

    @Test
    void englishIsSupportedAndUnknownLanguageFallsBackToDefaultVietnamese() {
        EmailTemplateRequest english = new EmailTemplateRequest(EmailTemplate.PASSWORD_RESET_NOTICE,
                "owner@example.test", Locale.ENGLISH, Map.of("supportUrl", "https://smartcattle.test/support"),
                Map.of(), null);
        EmailTemplateRequest french = new EmailTemplateRequest(EmailTemplate.PASSWORD_RESET_NOTICE,
                "owner@example.test", Locale.FRENCH, Map.of("supportUrl", "https://smartcattle.test/support"),
                Map.of(), null);

        assertThat(renderer.render(english).subject()).contains("Password");
        assertThat(renderer.render(french).subject()).contains("Mật khẩu");
    }

    @Test
    void missingOrUnknownVariablesAreRejected() {
        assertThatThrownBy(() -> renderer.render(new EmailTemplateRequest(EmailTemplate.FARM_EMAIL_VERIFICATION,
                "owner@example.test", Locale.ENGLISH, Map.of(), Map.of(), null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> renderer.render(new EmailTemplateRequest(EmailTemplate.FARM_EMAIL_VERIFICATION,
                "owner@example.test", Locale.ENGLISH, Map.of("admin", "true"),
                Map.of("actionUrl", "https://smartcattle.test/verify#token=abc"), null)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void recipientHeaderInjectionIsRejected() {
        assertThatThrownBy(() -> renderer.render(new EmailTemplateRequest(EmailTemplate.PASSWORD_RESET_NOTICE,
                "owner@example.test\r\nBcc: attacker@example.test", Locale.ENGLISH,
                Map.of("supportUrl", "https://smartcattle.test/support"), Map.of(), null)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void everyBusinessTemplateRendersInBothSupportedLanguagesWithoutUnresolvedVariables() {
        Map<EmailTemplate, Map<String, String>> values = Map.ofEntries(
                Map.entry(EmailTemplate.PASSWORD_RESET, Map.of("token", "abc", "actionUrl", "https://smartcattle.test/reset#token=abc")),
                Map.entry(EmailTemplate.PASSWORD_RESET_NOTICE, Map.of("supportUrl", "https://smartcattle.test/support")),
                Map.entry(EmailTemplate.FARM_EMAIL_VERIFICATION, Map.of("actionUrl", "https://smartcattle.test/verify#token=abc")),
                Map.entry(EmailTemplate.SECURITY_EVENT_NOTICE, Map.of("event", "PASSKEY_ADDED", "supportUrl", "https://smartcattle.test/support")),
                Map.entry(EmailTemplate.WORKER_INVITATION, Map.of("farmName", "Farm A", "actionUrl", "https://smartcattle.test/accept#token=abc")),
                Map.entry(EmailTemplate.PAYMENT_RECEIPT, Map.of("planName", "Plus", "amount", "100000", "currency", "VND", "reference", "R1", "appliedAt", "2026-09-29", "effectiveAt", "2026-10-01")),
                Map.entry(EmailTemplate.SUBSCRIPTION_CANCELLATION_SCHEDULED, Map.of("planName", "Plus", "effectiveAt", "2026-10-01")),
                Map.entry(EmailTemplate.SUBSCRIPTION_LIFECYCLE_RESOLVED, Map.of("status", "APPLIED", "planName", "Plus", "effectiveAt", "2026-10-01")),
                Map.entry(EmailTemplate.SUBSCRIPTION_EXPIRY_REMINDER, Map.of("planName", "Plus", "expiryAt", "2026-10-01", "days", "1", "downgradeAt", "2026-10-01")),
                Map.entry(EmailTemplate.SUPPORT_TICKET_RECEIPT, Map.of("ticketId", "T1", "ticketUrl", "https://smartcattle.test/support/T1")),
                Map.entry(EmailTemplate.SUPPORT_TICKET_PLATFORM_NOTICE, Map.of("ticketId", "T1", "ticketUrl", "https://smartcattle.test/support/T1")),
                Map.entry(EmailTemplate.SUPPORT_TICKET_UPDATE, Map.of("ticketId", "T1", "status", "CLOSED", "ticketUrl", "https://smartcattle.test/support/T1")),
                Map.entry(EmailTemplate.VACCINATION_REVIEW_NOTICE, Map.of("sessionId", "S1"))
        );
        for (EmailTemplate template : EmailTemplate.values()) {
            for (Locale locale : new Locale[] {Locale.forLanguageTag("vi"), Locale.ENGLISH}) {
                Map<String, String> plain = new HashMap<>(values.get(template));
                Map<String, String> secrets = new HashMap<>();
                for (String name : new String[] {"token", "actionUrl"}) {
                    if (plain.containsKey(name)) secrets.put(name, plain.remove(name));
                }
                EmailMessage message = renderer.render(new EmailTemplateRequest(template, "owner@example.test", locale,
                        plain, secrets, null));
                assertThat(message.subject()).as("subject %s %s", template, locale).isNotBlank();
                assertThat(message.body()).as("body %s %s", template, locale).isNotBlank().doesNotContain("%{");
            }
        }
    }
}
