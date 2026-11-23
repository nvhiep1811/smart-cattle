package com.smartcattle.core_service.domain.notifications.delivery;

import com.smartcattle.core_service.domain.notifications.dto.NotificationPreferences;
import com.smartcattle.core_service.domain.notifications.dto.NotificationPreferences.Channel;
import com.smartcattle.core_service.domain.notifications.dto.NotificationPreferences.Type;
import java.time.Instant;
import java.time.LocalTime;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NotificationQuietHoursTest {
    private final NotificationDeliveryPolicy policy = new NotificationDeliveryPolicy();

    @Test void disabledQuietHoursDoNotDelayAnExternalDelivery() {
        var preferences = preferences(false, null, null, "Asia/Ho_Chi_Minh");
        Instant now = Instant.parse("2026-11-09T16:00:00Z");
        assertThat(policy.nextAllowedAt(preferences, now)).isEqualTo(now);
    }

    @Test void overnightWindowUsesTheRecipientsZoneNotTheServerDate() {
        var preferences = preferences(true, "22:00", "07:00", "Asia/Ho_Chi_Minh");
        assertThat(policy.nextAllowedAt(preferences, Instant.parse("2026-11-09T16:00:00Z")))
                .isEqualTo(Instant.parse("2026-11-10T00:00:00Z"));
        assertThat(policy.nextAllowedAt(preferences, Instant.parse("2026-11-09T23:00:00Z")))
                .isEqualTo(Instant.parse("2026-11-10T00:00:00Z"));
    }

    @Test void sameDayWindowDoesNotPushDeliveryToTheNextDay() {
        var preferences = preferences(true, "10:00", "12:00", "UTC");
        assertThat(policy.nextAllowedAt(preferences, Instant.parse("2026-11-09T11:00:00Z")))
                .isEqualTo(Instant.parse("2026-11-09T12:00:00Z"));
    }

    @Test void startIsInclusiveAndEndIsExclusive() {
        var preferences = preferences(true, "10:00", "12:00", "UTC");
        assertThat(policy.nextAllowedAt(preferences, Instant.parse("2026-11-09T10:00:00Z")))
                .isEqualTo(Instant.parse("2026-11-09T12:00:00Z"));
        Instant end = Instant.parse("2026-11-09T12:00:00Z");
        assertThat(policy.nextAllowedAt(preferences, end)).isEqualTo(end);
    }

    @Test void outsideTheWindowDoesNotDelayOrTruncatePrecision() {
        var preferences = preferences(true, "22:00", "07:00", "Asia/Ho_Chi_Minh");
        Instant now = Instant.parse("2026-11-09T05:00:00.123456Z");
        assertThat(policy.nextAllowedAt(preferences, now)).isEqualTo(now);
    }

    @Test void springGapEndsAtTheFirstValidInstantNotAnInventedLocalTime() {
        var preferences = preferences(true, "01:00", "02:30", "America/New_York");
        assertThat(policy.nextAllowedAt(preferences, Instant.parse("2026-03-08T06:30:00Z")))
                .isEqualTo(Instant.parse("2026-03-08T07:00:00Z"));
    }

    @Test void fallOverlapNeverSchedulesIntoThePastDuringTheSecondOccurrence() {
        var preferences = preferences(true, "00:30", "01:30", "America/New_York");
        assertThat(policy.nextAllowedAt(preferences, Instant.parse("2026-11-01T05:15:00Z")))
                .isEqualTo(Instant.parse("2026-11-01T05:30:00Z"));
        assertThat(policy.nextAllowedAt(preferences, Instant.parse("2026-11-01T06:15:00Z")))
                .isEqualTo(Instant.parse("2026-11-01T06:30:00Z"));
    }

    @Test void aReminderThatExpiresDuringQuietHoursIsNotSentAfterItIsUseful() {
        var preferences = preferences(true, "22:00", "07:00", "Asia/Ho_Chi_Minh");
        assertThat(policy.nextAttempt(preferences, Instant.parse("2026-11-09T16:00:00Z"),
                Instant.parse("2026-11-09T23:00:00Z"))).isEmpty();
    }

    @Test void expiryExactlyAtTheFirstAllowedInstantIsStillExpired() {
        var preferences = preferences(true, "10:00", "12:00", "UTC");
        assertThat(policy.nextAttempt(preferences, Instant.parse("2026-11-09T11:00:00Z"),
                Instant.parse("2026-11-09T12:00:00Z"))).isEmpty();
        assertThat(policy.nextAttempt(preferences, Instant.parse("2026-11-09T11:00:00Z"),
                Instant.parse("2026-11-09T12:00:01Z")))
                .contains(Instant.parse("2026-11-09T12:00:00Z"));
    }

    @Test void disabledQuietHoursStillDoNotDeliverAnExpiredEvent() {
        var preferences = preferences(false, null, null, "UTC");
        Instant now = Instant.parse("2026-11-09T11:00:00Z");
        assertThat(policy.nextAttempt(preferences, now, now)).isEmpty();
        assertThat(policy.nextAttempt(preferences, now, now.minusSeconds(1))).isEmpty();
    }

    @Test void invalidPreferencesFailClosedRatherThanInventingATimeZoneOrWindow() {
        Instant now = Instant.parse("2026-11-09T11:00:00Z");
        assertThatThrownBy(() -> policy.nextAllowedAt(null, now)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> policy.nextAllowedAt(preferences(true, "10:00", "10:00", "UTC"), now))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> policy.nextAllowedAt(preferences(true, null, "12:00", "UTC"), now))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> policy.nextAllowedAt(preferences(false, null, null, "Bad/Zone"), now))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> policy.nextAllowedAt(preferences(false, "10:00", "12:00", "UTC"), now))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> policy.nextAllowedAt(preferences(false, null, null, "UTC"), null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static NotificationPreferences preferences(boolean enabled, String start, String end, String zone) {
        return new NotificationPreferences(Set.of(Type.WORK), Set.of(Channel.PUSH), enabled,
                start == null ? null : LocalTime.parse(start), end == null ? null : LocalTime.parse(end), zone);
    }
}
