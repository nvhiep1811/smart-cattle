package com.smartcattle.core_service.integration.email;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.time.Instant;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EmailTemplateRendererTest {
    private final EmailTemplateRenderer renderer = new EmailTemplateRenderer(Locale.forLanguageTag("vi"));

    @Test
    void securityNoticesExplainWhenToContactSupportBeforeTheContactButton() {
        for (EmailTemplate template : new EmailTemplate[]{EmailTemplate.PASSWORD_RESET_NOTICE, EmailTemplate.SECURITY_EVENT_NOTICE}) {
            for (String language : new String[]{"vi", "en"}) {
                Map<String, String> variables = new HashMap<>(Map.of("supportUrl", "mailto:support@smartcattle.test"));
                if (template == EmailTemplate.SECURITY_EVENT_NOTICE) variables.put("event", "Passkey added");
                var mail = renderer.render(new EmailTemplateRequest(template, "owner@example.test",
                        Locale.forLanguageTag(language), variables, Map.of(), null));
                String instruction = language.equals("vi")
                        ? "Nếu không phải bạn thực hiện, hãy liên hệ hỗ trợ ngay."
                        : "If this was not you, contact support immediately.";
                var paragraph = Pattern.compile("<p\\b[^>]*>" + Pattern.quote(instruction) + "</p>")
                        .matcher(mail.htmlBody());
                assertThat(paragraph.find()).as("visible instruction %s %s", template, language).isTrue();
                assertThat(paragraph.start()).isLessThan(mail.htmlBody().indexOf("href="));
                assertThat(mail.htmlBody().split(Pattern.quote(instruction), -1)).hasSize(2);
            }
        }
    }

    @Test
    void scheduledCancellationLabelsThePlanAndDateAsCancellationRatherThanNewAccess() {
        for (String language : new String[]{"vi", "en"}) {
            var mail = renderer.render(new EmailTemplateRequest(EmailTemplate.SUBSCRIPTION_CANCELLATION_SCHEDULED,
                    "owner@example.test", Locale.forLanguageTag(language),
                    Map.of("planName", "Plus", "effectiveAt", "2026-11-08T10:00:00Z"), Map.of(), null));
            assertThat(mail.htmlBody()).contains(language.equals("vi") ? ">Gói được hủy<" : ">Plan scheduled for cancellation<",
                            language.equals("vi") ? ">Hủy gói từ<" : ">Cancellation takes effect on<")
                    .doesNotContain(language.equals("vi") ? ">Có hiệu lực từ<" : ">Effective from<");
            assertThat(mail.htmlBody()).contains("Plus", language.equals("vi")
                    ? "08/11/2026, 17:00:00 (UTC+07:00)" : "08 Nov 2026, 17:00:00 (UTC+07:00)");
        }
    }

    @Test
    void appliedCancellationLabelsTheFormerPlanWithoutRelabellingPlanChangesOrLegacyMail() {
        for (String language : new String[]{"vi", "en"}) {
            for (String kind : new String[]{"CANCELLATION", "PLAN_CHANGE", ""}) {
                Map<String, String> variables = new HashMap<>(Map.of("planName", "Plus", "status", "APPLIED",
                        "effectiveAt", "2026-11-08T10:00:00Z"));
                if (!kind.isEmpty()) variables.put("changeType", kind);
                var mail = renderer.render(new EmailTemplateRequest(EmailTemplate.SUBSCRIPTION_LIFECYCLE_RESOLVED,
                        "owner@example.test", Locale.forLanguageTag(language), variables, Map.of(), null));
                if (kind.equals("CANCELLATION")) {
                    assertThat(mail.htmlBody()).contains(language.equals("vi") ? ">Gói đã hủy<" : ">Cancelled plan<",
                                    language.equals("vi") ? ">Hủy gói từ<" : ">Cancelled on<")
                            .doesNotContain(language.equals("vi") ? ">Có hiệu lực từ<" : ">Effective from<");
                } else {
                    assertThat(mail.htmlBody()).contains(language.equals("vi") ? ">Gói dịch vụ<" : ">Plan<",
                                    language.equals("vi") ? ">Có hiệu lực từ<" : ">Effective from<")
                            .doesNotContain(language.equals("vi") ? ">Gói đã hủy<" : ">Cancelled plan<");
                }
            }
        }
    }

    @Test
    void contactFallbackIsClickableAndShowsAnAddressWithoutTheMailtoPrefix() {
        for (EmailTemplate template : new EmailTemplate[]{EmailTemplate.PASSWORD_RESET_NOTICE, EmailTemplate.SECURITY_EVENT_NOTICE}) {
            for (String language : new String[]{"vi", "en"}) {
                Map<String, String> variables = new HashMap<>(Map.of("supportUrl", "mailto:support@smartcattle.test"));
                if (template == EmailTemplate.SECURITY_EVENT_NOTICE) variables.put("event", "Passkey added");
                var mail = renderer.render(new EmailTemplateRequest(template, "owner@example.test",
                        Locale.forLanguageTag(language), variables, Map.of(), null));
                assertThat(mail.htmlBody()).containsPattern("<a\\b[^>]*href=\"mailto:support@smartcattle\\.test\"[^>]*>\\s*support@smartcattle\\.test\\s*</a>")
                        .doesNotContain(">mailto:", "trình duyệt", "browser");
                assertThat(mail.htmlBody()).contains(language.equals("vi") ? "ứng dụng email" : "email app");
                assertThat(mail.body()).contains("mailto:support@smartcattle.test").doesNotContain("<a");
            }
        }
    }

    @Test
    void fallbackWebLinkKeepsItsEntireFragmentAndIsClickableAndCopyable() {
        String url = "https://smartcattle.test/verify#token=abc&source=email";
        var request = new EmailTemplateRequest(EmailTemplate.FARM_EMAIL_VERIFICATION, "owner@example.test",
                Locale.ENGLISH, Map.of(), Map.of("actionUrl", url), null);
        var mail = renderer.render(request);
        String escaped = Pattern.quote("https://smartcattle.test/verify#token=abc&amp;source=email");
        assertThat(mail.htmlBody()).containsPattern("<a\\b[^>]*href=\"" + escaped + "\"[^>]*>\\s*" + escaped + "\\s*</a>");
        assertThat(mail.body()).contains(url).doesNotContain("<a");
    }

    @Test
    void primaryResetLinkAppearsBeforeTheManualTokenAlternative() {
        for (String language : new String[]{"vi", "en"}) {
            var mail = renderer.render(new EmailTemplateRequest(EmailTemplate.PASSWORD_RESET,
                    "owner@example.test", Locale.forLanguageTag(language), Map.of(),
                    Map.of("token", "fixture-token", "actionUrl", "https://smartcattle.test/reset#token=fixture-token"),
                    Instant.parse("2030-03-08T10:00:00Z")));
            int action = mail.htmlBody().indexOf("href=");
            int manual = mail.htmlBody().indexOf(language.equals("vi") ? "Mã dùng một lần" : "One-time code");
            assertThat(action).isNotNegative().isLessThan(manual);
        }
    }

    @Test
    void reminderExpiryDoesNotRepeatAnOutboxDeliveryDeadlineAsALinkDeadline() {
        Instant expiry = Instant.parse("2026-10-08T10:00:00Z");
        var mail = renderer.render(new EmailTemplateRequest(EmailTemplate.SUBSCRIPTION_EXPIRY_REMINDER,
                "owner@example.test", Locale.ENGLISH,
                Map.of("planName", "Plus", "days", "7", "expiryAt", expiry.toString()), Map.of(), expiry));
        String date = "08 Oct 2026, 17:00:00 (UTC+07:00)";
        assertThat(mail.htmlBody().split(Pattern.quote(date), -1)).hasSize(2);
        assertThat(mail.body().split(Pattern.quote(date), -1)).hasSize(2);
    }

    @Test
    void inboxPreviewDescribesTheActualLifecycleAndSupportVariant() {
        var cancellation = renderer.render(new EmailTemplateRequest(EmailTemplate.SUBSCRIPTION_LIFECYCLE_RESOLVED,
                "owner@example.test", Locale.ENGLISH,
                Map.of("planName", "Plus", "status", "APPLIED", "changeType", "CANCELLATION",
                        "effectiveAt", "2026-10-08T10:00:00Z"), Map.of(), null));
        assertThat(cancellation.htmlBody()).containsPattern("<div\\b[^>]*>Your farm has moved to the default plan after cancellation\\.</div>");
        var reply = renderer.render(new EmailTemplateRequest(EmailTemplate.SUPPORT_TICKET_UPDATE,
                "owner@example.test", Locale.ENGLISH,
                Map.of("ticketId", "T1", "status", "ADMIN_REPLY", "ticketUrl", "https://smartcattle.test/support/T1"), Map.of(), null));
        assertThat(reply.htmlBody()).containsPattern("<div\\b[^>]*>New reply from the SmartCattle support team\\.</div>");
    }

    @Test
    void optionalPlainTextSectionsKeepTheirSentenceBoundaries() {
        for (String language : new String[]{"vi", "en"}) {
            var locale = Locale.forLanguageTag(language);
            var receipt = renderer.render(new EmailTemplateRequest(EmailTemplate.PAYMENT_RECEIPT,
                    "owner@example.test", locale,
                    Map.of("planName", "Plus", "amount", "100000", "currency", "VND", "reference", "R1",
                            "appliedAt", "2026-10-08T10:00:00Z", "effectiveAt", "2026-11-08T10:00:00Z"), Map.of(), null));
            assertThat(receipt.body()).contains(language.equals("vi") ? ".\nCó hiệu lực từ:" : ".\nEffective from:");
            var reminder = renderer.render(new EmailTemplateRequest(EmailTemplate.SUBSCRIPTION_EXPIRY_REMINDER,
                    "owner@example.test", locale,
                    Map.of("planName", "Plus", "days", "1", "expiryAt", "2026-10-08T10:00:00Z",
                            "downgradeAt", "2026-10-08T10:00:00Z"), Map.of(), null));
            assertThat(reminder.body()).contains(language.equals("vi") ? ".\nNgày chuyển về" : ".\nDefault-plan date");
        }
    }

    @Test
    void supersededCancellationDoesNotPresentAnObsoleteDateAsCurrentlyEffective() {
        for (String language : new String[]{"vi", "en"}) {
            for (boolean legacy : new boolean[]{false, true}) {
                Map<String, String> variables = new HashMap<>(Map.of("planName", "Plus", "status", "SUPERSEDED",
                        "effectiveAt", "2026-10-08T10:00:00Z"));
                if (!legacy) variables.put("changeType", "CANCELLATION");
                var mail = renderer.render(new EmailTemplateRequest(EmailTemplate.SUBSCRIPTION_LIFECYCLE_RESOLVED,
                        "owner@example.test", Locale.forLanguageTag(language), variables, Map.of(), null));
                assertThat(mail.htmlBody()).contains(language.equals("vi") ? ">Dự kiến trước đây<" : ">Previously scheduled for<")
                        .doesNotContain(language.equals("vi") ? ">Có hiệu lực từ<" : ">Effective from<");
                if (legacy) assertThat(mail.htmlBody()).doesNotContain("hủy gói", "cancellation");
            }
        }
    }

    @Test
    void paymentAmountsHaveLocaleGroupingAndOptionalDatesDoNotLeaveDanglingSentences() {
        for (String language : new String[]{"vi", "en"}) {
            EmailMessage mail = renderer.render(new EmailTemplateRequest(EmailTemplate.PAYMENT_RECEIPT,
                    "owner@example.test", Locale.forLanguageTag(language),
                    Map.of("planName", "Plus", "amount", "100000", "currency", "VND", "reference", "R1",
                            "appliedAt", "2026-10-08T10:00:00Z"), Map.of(), null));
            String amount = language.equals("vi") ? "100.000 ₫" : "100,000 VND";
            assertThat(mail.body()).contains(amount).doesNotContain("100000", "Hiệu lực:", "Effective:");
            assertThat(mail.htmlBody()).contains(amount).doesNotContain(">100000<");
            EmailMessage reminder = renderer.render(new EmailTemplateRequest(EmailTemplate.SUBSCRIPTION_EXPIRY_REMINDER,
                    "owner@example.test", Locale.forLanguageTag(language),
                    Map.of("planName", "Plus", "days", "1", "expiryAt", "2026-10-08T10:00:00Z"), Map.of(), null));
            assertThat(reminder.body()).doesNotContain("Ngày chuyển về", "Default-plan date");
        }
    }

    @Test
    void supportReplyIsAnUpdateRatherThanTicketStatusAndStatesAreLocalized() {
        for (String language : new String[]{"vi", "en"}) {
            for (String status : new String[]{"OPEN", "IN_PROGRESS", "RESOLVED", "CLOSED", "ADMIN_REPLY"}) {
                EmailMessage mail = renderer.render(new EmailTemplateRequest(EmailTemplate.SUPPORT_TICKET_UPDATE,
                        "owner@example.test", Locale.forLanguageTag(language),
                        Map.of("ticketId", "T1", "status", status, "ticketUrl", "https://smartcattle.test/support/T1"), Map.of(), null));
                assertThat(mail.body()).doesNotContain(status);
                assertThat(mail.htmlBody()).doesNotContain(">" + status + "<");
                if (status.equals("ADMIN_REPLY")) assertThat(mail.htmlBody())
                        .contains(language.equals("vi") ? "đội hỗ trợ" : "support team")
                        .doesNotContain(language.equals("vi") ? ">Trạng thái<" : ">Status<");
            }
        }
    }

    @Test
    void lifecycleNoticeDistinguishesCancellationFromPlanChangeAndSupportsLegacyPayloads() {
        for (String kind : new String[]{"CANCELLATION", "PLAN_CHANGE", ""}) {
            Map<String, String> plain = new HashMap<>(Map.of("planName", "Plus", "status", "APPLIED",
                    "effectiveAt", "2026-10-08T10:00:00Z"));
            if (!kind.isEmpty()) plain.put("changeType", kind);
            EmailMessage mail = renderer.render(new EmailTemplateRequest(EmailTemplate.SUBSCRIPTION_LIFECYCLE_RESOLVED,
                    "owner@example.test", Locale.forLanguageTag("vi"), plain, Map.of(), null));
            assertThat(mail.body()).doesNotContain("APPLIED");
            assertThat(mail.htmlBody()).doesNotContain(">APPLIED<");
            if (kind.equals("CANCELLATION")) assertThat(mail.htmlBody()).contains("hủy gói", "gói mặc định");
            else if (kind.equals("PLAN_CHANGE")) assertThat(mail.htmlBody()).contains("Thay đổi gói đã có hiệu lực");
            else assertThat(mail.htmlBody()).doesNotContain("Đã hủy gói");
        }
    }

    @Test
    void delayedSecretMailUsesItsDeadlineInsteadOfPromisingAnotherTwentyFourHours() {
        for (EmailTemplate template : new EmailTemplate[]{EmailTemplate.WORKER_INVITATION, EmailTemplate.FARM_EMAIL_VERIFICATION}) {
            EmailMessage mail = renderer.render(new EmailTemplateRequest(template, "owner@example.test", Locale.ENGLISH,
                    template == EmailTemplate.WORKER_INVITATION ? Map.of("farmName", "Farm A") : Map.of(),
                    Map.of("actionUrl", "https://smartcattle.test/verify#token=abc"), Instant.parse("2026-10-08T10:00:00Z")));
            assertThat(mail.body()).contains("08 Oct 2026, 17:00:00 (UTC+07:00)").doesNotContain("24 hours");
            assertThat(mail.htmlBody()).doesNotContain("24 hours");
        }
    }

    @Test
    void htmlEscapesUserContentWithoutEvaluatingInsertedExpressions() {
        String farm = "<script>alert(1)</script> [[${7*7}]] %{actionUrl}";
        EmailMessage mail = renderer.render(new EmailTemplateRequest(EmailTemplate.WORKER_INVITATION,
                "worker@example.test", Locale.ENGLISH, Map.of("farmName", farm),
                Map.of("actionUrl", "https://smartcattle.test/invite#token=abc"), null));
        assertThat(mail.body()).contains(farm);
        assertThat(mail).extracting("htmlBody").asString()
                .contains("&lt;script&gt;", "[[${7*7}]]", "%{actionUrl}", "https://smartcattle.test/invite#token=abc")
                .doesNotContain("<script>", "th:text=", "th:href=");
    }

    @Test
    void unsafeActionLinksAreRejectedRatherThanEmittedIntoHtml() {
        for (String url : new String[]{"javascript:alert(1)", "data:text/html,test", "//evil.test",
                "https://user:pass@evil.test/reset", "https://smartcattle.test/reset\r\nBcc:evil@test.com",
                "mailto:evil@test.com"}) {
            assertThatThrownBy(() -> renderer.render(new EmailTemplateRequest(EmailTemplate.FARM_EMAIL_VERIFICATION,
                    "owner@example.test", Locale.ENGLISH, Map.of(), Map.of("actionUrl", url), null)))
                    .as("URL %s", url).isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Invalid email link").hasNoCause();
        }
    }

    @Test
    void supportMailtoAndLocalDevLinksRemainSupported() {
        EmailMessage mail = renderer.render(new EmailTemplateRequest(EmailTemplate.PASSWORD_RESET_NOTICE,
                "owner@example.test", Locale.ENGLISH, Map.of("supportUrl", "mailto:support@smartcattle.test"), Map.of(), null));
        assertThat(mail).extracting("htmlBody").asString().contains("href=\"mailto:support@smartcattle.test\"");
        EmailMessage local = renderer.render(new EmailTemplateRequest(EmailTemplate.FARM_EMAIL_VERIFICATION,
                "owner@example.test", Locale.ENGLISH, Map.of(),
                Map.of("actionUrl", "http://localhost:5173/verify#token=abc"), null));
        assertThat(local).extracting("htmlBody").asString().contains("http://localhost:5173/verify#token=abc");
    }

    @Test
    void actualExpiryIsShownAndMissingOptionalLinksDoNotProduceEmptyButtons() {
        EmailMessage mail = renderer.render(new EmailTemplateRequest(EmailTemplate.PASSWORD_RESET,
                "owner@example.test", Locale.ENGLISH, Map.of(), Map.of("token", "abc"),
                Instant.parse("2026-10-08T10:00:00Z")));
        assertThat(mail.body()).contains("08 Oct 2026, 17:00:00 (UTC+07:00)");
        assertThat(mail).extracting("htmlBody").asString().contains("08 Oct 2026, 17:00:00 (UTC+07:00)", "abc")
                .doesNotContain("href=\"\"", "null");
        assertThat(mail.toString()).doesNotContain("abc");
    }

    @Test
    void expiresAtUsesLocalizedVietnamTimeForEverySecretLinkTemplate() {
        for (EmailTemplate template : new EmailTemplate[]{EmailTemplate.PASSWORD_RESET,
                EmailTemplate.FARM_EMAIL_VERIFICATION, EmailTemplate.WORKER_INVITATION}) {
            Map<String, String> plain = template == EmailTemplate.WORKER_INVITATION
                    ? Map.of("farmName", "Farm A") : Map.of();
            Map<String, String> secret = template == EmailTemplate.PASSWORD_RESET
                    ? Map.of("token", "abc") : Map.of("actionUrl", "https://smartcattle.test/verify#token=abc");
            for (String language : new String[]{"vi", "en"}) {
                EmailMessage mail = renderer.render(new EmailTemplateRequest(template, "owner@example.test",
                        Locale.forLanguageTag(language), plain, secret, Instant.parse("2026-10-08T10:00:00Z")));
                String expected = "vi".equals(language) ? "08/10/2026, 17:00:00 (UTC+07:00)"
                        : "08 Oct 2026, 17:00:00 (UTC+07:00)";
                assertThat(mail.body()).as("%s %s text", template, language).contains(expected)
                        .doesNotContain("2026-10-08T10:00:00Z", "(UTC):");
                assertThat(mail.htmlBody()).as("%s %s HTML", template, language).contains(expected)
                        .doesNotContain("2026-10-08T10:00:00Z", "(UTC)");
            }
        }
    }

    @Test
    void businessDatesAreFormattedConsistentlyInTextAndHtmlWithoutChangingRequest() {
        Map<EmailTemplate, Map<String, String>> values = Map.of(
                EmailTemplate.PAYMENT_RECEIPT, Map.of("planName", "Plus", "amount", "100000", "currency", "VND",
                        "reference", "R1", "appliedAt", "2026-10-08T10:00:00Z", "effectiveAt", "2026-10-08T10:00:00Z"),
                EmailTemplate.SUBSCRIPTION_CANCELLATION_SCHEDULED, Map.of("planName", "Plus", "effectiveAt", "2026-10-08T10:00:00Z"),
                EmailTemplate.SUBSCRIPTION_LIFECYCLE_RESOLVED, Map.of("planName", "Plus", "status", "APPLIED", "effectiveAt", "2026-10-08T10:00:00Z"),
                EmailTemplate.SUBSCRIPTION_EXPIRY_REMINDER, Map.of("planName", "Plus", "days", "1",
                        "expiryAt", "2026-10-08T10:00:00Z", "downgradeAt", "2026-10-08T10:00:00Z"));
        for (var entry : values.entrySet()) for (String language : new String[]{"vi", "en"}) {
            EmailTemplateRequest request = new EmailTemplateRequest(entry.getKey(), "owner@example.test",
                    Locale.forLanguageTag(language), entry.getValue(), Map.of(), null);
            EmailMessage mail = renderer.render(request);
            String expected = "vi".equals(language) ? "08/10/2026, 17:00:00 (UTC+07:00)"
                    : "08 Oct 2026, 17:00:00 (UTC+07:00)";
            assertThat(mail.body()).contains(expected).doesNotContain("2026-10-08T10:00:00Z");
            assertThat(mail.htmlBody()).contains(expected).doesNotContain("2026-10-08T10:00:00Z");
            assertThat(request.variables()).isEqualTo(entry.getValue());
        }
    }

    @Test
    void dateOnlyValuesStayDateOnlyAndLegacyUnzonedOrInvalidValuesAreNotGuessed() {
        for (String language : new String[]{"vi", "en"}) {
            for (String input : new String[]{"2026-10-08", "2026-10-08T10:00:00", "legacy-date"}) {
                String expected = "2026-10-08".equals(input)
                        ? ("vi".equals(language) ? "08/10/2026" : "08 Oct 2026") : input;
                EmailMessage mail = renderer.render(new EmailTemplateRequest(
                        EmailTemplate.SUBSCRIPTION_CANCELLATION_SCHEDULED, "owner@example.test",
                        Locale.forLanguageTag(language), Map.of("planName", "Plus", "effectiveAt", input), Map.of(), null));
                assertThat(mail.body()).contains(expected).doesNotContain("UTC+");
                assertThat(mail.htmlBody()).contains(expected).doesNotContain("UTC+");
            }
        }
    }

    @Test
    void conversionUsesInstantOffsetAndHandlesYearRolloverWithoutFormattingOtherFields() {
        String literal = "2026-10-08T10:00:00Z";
        for (String input : new String[]{"2026-12-31T18:30:45Z", "2027-01-01T01:30:45+07:00"}) {
            EmailMessage mail = renderer.render(new EmailTemplateRequest(
                    EmailTemplate.PAYMENT_RECEIPT, "owner@example.test", Locale.ENGLISH,
                    Map.of("planName", literal, "amount", "100000", "currency", "VND", "reference", "R1",
                            "appliedAt", input), Map.of(), null));
            assertThat(mail.body()).contains("01 Jan 2027, 01:30:45 (UTC+07:00)", literal);
            assertThat(mail.htmlBody()).contains("01 Jan 2027, 01:30:45 (UTC+07:00)", literal);
        }
    }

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
                Map.entry(EmailTemplate.ACCOUNT_EMAIL_VERIFICATION, Map.of("actionUrl", "https://smartcattle.test/verify-account#token=abc")),
                Map.entry(EmailTemplate.SECURITY_EVENT_NOTICE, Map.of("event", "PASSKEY_ADDED", "supportUrl", "https://smartcattle.test/support")),
                Map.entry(EmailTemplate.WORKER_INVITATION, Map.of("farmName", "Farm A", "actionUrl", "https://smartcattle.test/accept#token=abc")),
                Map.entry(EmailTemplate.MEMBERSHIP_INVITATION, Map.of("farmName", "Farm A", "actionUrl", "https://smartcattle.test/membership-invitation#token=abc")),
                Map.entry(EmailTemplate.PAYMENT_RECEIPT, Map.of("planName", "Plus", "amount", "100000", "currency", "VND", "reference", "R1", "appliedAt", "2026-09-29", "effectiveAt", "2026-10-01")),
                Map.entry(EmailTemplate.SUBSCRIPTION_CANCELLATION_SCHEDULED, Map.of("planName", "Plus", "effectiveAt", "2026-10-01")),
                Map.entry(EmailTemplate.SUBSCRIPTION_LIFECYCLE_RESOLVED, Map.of("status", "APPLIED", "planName", "Plus", "effectiveAt", "2026-10-01")),
                Map.entry(EmailTemplate.SUBSCRIPTION_EXPIRY_REMINDER, Map.of("planName", "Plus", "expiryAt", "2026-10-01", "days", "1", "downgradeAt", "2026-10-01")),
                Map.entry(EmailTemplate.SUPPORT_TICKET_RECEIPT, Map.of("ticketId", "T1", "ticketUrl", "https://smartcattle.test/support/T1")),
                Map.entry(EmailTemplate.SUPPORT_TICKET_PLATFORM_NOTICE, Map.of("ticketId", "T1", "ticketUrl", "https://smartcattle.test/support/T1")),
                Map.entry(EmailTemplate.SUPPORT_TICKET_UPDATE, Map.of("ticketId", "T1", "status", "CLOSED", "ticketUrl", "https://smartcattle.test/support/T1")),
                Map.entry(EmailTemplate.VACCINATION_REVIEW_NOTICE, Map.of("sessionId", "S1")),
                Map.entry(EmailTemplate.PLATFORM_PAYMENT_REVIEW, Map.of("amount", "100000", "currency", "VND", "actionUrl", "https://admin.smartcattle.test/users/farms/F1")),
                Map.entry(EmailTemplate.FARM_NOTIFICATION, Map.of("actionUrl", "https://smartcattle.test/notifications/event"))
        );
        for (EmailTemplate template : EmailTemplate.values()) {
            for (Locale locale : new Locale[] {Locale.forLanguageTag("vi"), Locale.ENGLISH}) {
                Map<String, String> plain = new HashMap<>(values.get(template));
                Map<String, String> secrets = new HashMap<>();
                for (String name : new String[] {"token", "actionUrl"}) {
                    // Console links carry no secret: they stay plain.
                    if (plain.containsKey(name) && template != EmailTemplate.FARM_NOTIFICATION
                            && template != EmailTemplate.PLATFORM_PAYMENT_REVIEW) secrets.put(name, plain.remove(name));
                }
                EmailMessage message = renderer.render(new EmailTemplateRequest(template, "owner@example.test", locale,
                        plain, secrets, null));
                assertThat(message.subject()).as("subject %s %s", template, locale).isNotBlank();
                assertThat(message.body()).as("body %s %s", template, locale).isNotBlank().doesNotContain("%{");
                assertThat(message).extracting("htmlBody").asString()
                        .contains("lang=\"" + locale.getLanguage() + "\"", "role=\"presentation\"", "<h1", "SmartCattle")
                        .doesNotContain("th:text=", "th:if=", "<script", "href=\"\"");
            }
        }
    }
}
