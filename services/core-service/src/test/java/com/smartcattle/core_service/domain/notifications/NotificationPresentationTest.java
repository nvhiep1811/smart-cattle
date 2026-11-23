package com.smartcattle.core_service.domain.notifications;

import com.smartcattle.core_service.domain.notifications.dto.NotificationView;
import com.smartcattle.core_service.domain.notifications.service.NotificationPresentation;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.context.support.ResourceBundleMessageSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class NotificationPresentationTest {
    private final NotificationPresentation presentation = new NotificationPresentation(bundle());
    @AfterEach void clearLocale() { LocaleContextHolder.resetLocaleContext(); }

    @Test void changingLanguageNeverChangesStoredTextIdentityOrEventParameters() {
        var row = row("WORK_ASSIGNED", Map.of());
        LocaleContextHolder.setLocale(Locale.ENGLISH);
        var en = presentation.present(row);
        assertThat(en.title()).isEqualTo("Task assigned");
        LocaleContextHolder.setLocale(Locale.forLanguageTag("vi"));
        var vi = presentation.present(row);
        assertThat(vi.title()).isEqualTo("Công việc được phân công");
        assertThat(row.title()).isEqualTo("Original title");
        assertThat(en.id()).isEqualTo(vi.id());
        assertThat(en.sentAt()).isEqualTo(vi.sentAt());
        assertThat(en.eventParams()).isEqualTo(row.eventParams());
    }

    @Test void legacyAndUnknownEventsAreNeverGuessedFromTheirText() {
        for (String code : new String[] { null, "FUTURE_EVENT" }) {
            var row = row(code, Map.of());
            assertThat(presentation.present(row)).isSameAs(row);
        }
    }

    @Test void futureMetadataWithAnExplicitJsonNullRemainsReadable() {
        var params = new LinkedHashMap<String, Object>(); params.put("futureValue", null);
        assertThatCode(() -> {
            var original = row("FUTURE_EVENT", params);
            assertThat(presentation.present(original)).isSameAs(original);
            params.put("lateMutation", true);
            assertThat(original.eventParams()).containsEntry("futureValue", null).doesNotContainKey("lateMutation");
        }).doesNotThrowAnyException();
    }

    @Test void aRejectedRequestPreservesTheOwnersOriginalReason() {
        LocaleContextHolder.setLocale(Locale.ENGLISH);
        var row = row("FIELD_REQUEST_DECIDED", Map.of("status", "REJECTED", "decisionNote", "Chưa cần mua thêm"));
        var result = presentation.present(row);
        assertThat(result.title()).isEqualTo("Request rejected");
        assertThat(result.content()).isEqualTo("Chưa cần mua thêm");
    }

    @Test void severityAndDateOnlyReminderUseStructuredParameters() {
        LocaleContextHolder.setLocale(Locale.ENGLISH);
        assertThat(presentation.present(row("HEALTH_RECORDED", Map.of("severity", "SEVERE"))).content())
                .isEqualTo("Recorded severity: Severe.");
        assertThat(presentation.present(row("WORK_DUE", Map.of("scheduledAt", "2026-10-27T00:00:00", "dateOnly", true))).content())
                .isEqualTo("Scheduled date: 27/10/2026; time not yet specified.");
    }

    private NotificationView row(String code, Map<String, Object> params) {
        return new NotificationView(UUID.randomUUID(), UUID.randomUUID(), "WORK", "Original title", "Original content",
                "NORMAL", Instant.parse("2026-10-27T00:00:00Z"), null, "WORK_TASK", UUID.randomUUID(), code, params);
    }
    private static ResourceBundleMessageSource bundle() {
        var source = new ResourceBundleMessageSource(); source.setBasename("messages");
        source.setDefaultEncoding("UTF-8"); source.setFallbackToSystemLocale(false); return source;
    }
}
