package com.smartcattle.core_service.integration.operations.vaccination;

import com.smartcattle.core_service.domain.operations.vaccination.verification.VaccinationVerificationNotificationPublisher;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent.Code;
import com.smartcattle.core_service.domain.notifications.api.NotificationResourceAuthority;
import com.fasterxml.jackson.core.type.TypeReference;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/** Real saved sessions/review history drive channel intents; no email or push provider is used. */
class VaccinationNotificationIntegrationTest extends VaccinationReviewFixture {
    @Autowired VaccinationVerificationNotificationPublisher publication;
    @Autowired List<NotificationResourceAuthority> authorities;

    private void preferences(Actor owner, String channels) {
        jdbc.update("""
                INSERT INTO notification_preferences(id,farm_membership_id,enabled_types,channels,quiet_hours_enabled,time_zone)
                VALUES (?,?, '{HEALTH}',?::text[],false,'Asia/Ho_Chi_Minh')
                ON CONFLICT(farm_membership_id) DO UPDATE SET enabled_types=excluded.enabled_types,channels=excluded.channels
                """, UUID.randomUUID(), membership(owner), channels);
    }

    @Test void pushOnlySubmissionHasAnIndependentEventAndNoInboxOrLegacyEmail() throws Exception {
        Prepared p = prepared(1); preferences(p.owner(), "{PUSH}");
        // Prepared emitted an inbox occurrence; use an actual later inconclusive review as a new occurrence.
        review(p, p.records().getFirst(), "INCONCLUSIVE", 200);
        var events = jdbc.queryForList("""
                SELECT id,event_code,event_params::text FROM notification_events
                WHERE farm_id=? AND related_resource_id=? AND event_params->>'eventType'='REVIEW_NEEDED'
                ORDER BY created_at
                """, p.owner().farm(), p.session());
        assertThat(events).hasSize(2);
        UUID latest = (UUID) events.getLast().get("id");
        assertThat(events.getLast().get("event_code")).isEqualTo("VACCINATION_REVIEW");
        assertThat(events.getLast().get("event_params").toString()).doesNotContain("Independent observation");
        assertThat(jdbc.queryForList("SELECT channel FROM notification_deliveries WHERE event_id=?", String.class, latest)).containsExactly("PUSH");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications WHERE source_event_id=?", Integer.class, latest)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE idempotency_key LIKE ?", Integer.class, "vaccination:" + p.owner().farm() + ":%")).isZero();
    }

    @Test void emailWithoutMailboxProofIsSkippedWithoutFailingTheSavedReview() throws Exception {
        Prepared p = prepared(1); preferences(p.owner(), "{EMAIL}");
        jdbc.update("DELETE FROM account_mailbox_proofs WHERE user_id=?", p.owner().user());
        var result = review(p, p.records().getFirst(), "DISPUTED", 200);
        assertThat(result.path("status").asText()).isEqualTo("DISPUTED");
        assertThat(jdbc.queryForList("""
                SELECT d.state FROM notification_deliveries d JOIN notification_events e ON e.id=d.event_id
                WHERE e.farm_id=? AND e.related_resource_id=? AND e.event_params->>'eventType'='DISPUTE'
                """, String.class, p.owner().farm(), p.session())).containsExactly("SKIPPED_NO_VERIFIED_EMAIL");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE idempotency_key LIKE ?", Integer.class, "vaccination:" + p.owner().farm() + ":%")).isZero();
    }

    @Test void replayPublishesOneOccurrenceAndPreservesLegacyDedupKey() throws Exception {
        Prepared p = prepared(1); long version = version(p.owner(), p.session());
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            publication.publish(p.owner().farm(), p.session(), version, "REVIEW_NEEDED");
            publication.publish(p.owner().farm(), p.session(), version, "REVIEW_NEEDED");
        });
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification_events WHERE farm_id=? AND related_resource_id=?", Integer.class, p.owner().farm(), p.session())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications WHERE farm_id=? AND verification_event_key=?", Integer.class,
                p.owner().farm(), p.session() + ":" + version + ":REVIEW_NEEDED")).isEqualTo(1);
    }

    @Test void wrongFarmOrInventedDisputeCannotPublishAnOccurrence() throws Exception {
        Prepared p = prepared(1); Actor other = owner();
        long version = version(p.owner(), p.session());
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            publication.publish(other.farm(), p.session(), version, "REVIEW_NEEDED");
            publication.publish(p.owner().farm(), p.session(), version, "DISPUTE");
            publication.publish(p.owner().farm(), p.session(), version + 100, "REVIEW_NEEDED");
            publication.publish(p.owner().farm(), p.session(), version, "UNKNOWN");
        });
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications WHERE farm_id=? AND related_resource_id=?", Integer.class, other.farm(), p.session())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications WHERE farm_id=? AND related_resource_id=?", Integer.class, p.owner().farm(), p.session())).isEqualTo(1);
    }

    @Test void completedSessionDoesNotAcquireAReviewAlertAgain() throws Exception {
        Prepared p = prepared(1);
        review(p, p.records().getFirst(), "CONFIRMED", 200); confirm(p); resolve(p, "ACCEPT", 200);
        long current = version(p.owner(), p.session());
        new TransactionTemplate(transactions).executeWithoutResult(tx -> publication.publish(p.owner().farm(), p.session(), current, "REVIEW_NEEDED"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications WHERE farm_id=? AND related_resource_id=?", Integer.class, p.owner().farm(), p.session())).isEqualTo(1);
    }

    @Test void queuedNoticeSurvivesMaterialConfirmationButNotSessionAcceptance() throws Exception {
        Prepared p = prepared(1);
        var rows = jdbc.queryForList("SELECT * FROM notification_events WHERE farm_id=? AND related_resource_id=?", p.owner().farm(), p.session());
        assertThat(rows).hasSize(1);
        var row = rows.getFirst();
        var event = new NotificationEvent(p.owner().farm(), (UUID) row.get("recipient_user_id"),
                (UUID) row.get("recipient_membership_id"), Code.valueOf(row.get("event_code").toString()),
                p.session(), row.get("occurrence_revision").toString(), (UUID) row.get("actor_user_id"),
                json.readValue(row.get("event_params").toString(), new TypeReference<Map<String, Object>>() {}),
                ((Timestamp) row.get("expires_at")).toInstant());
        var authority = authorities.stream().filter(a -> a.codes().contains(event.code())).findFirst().orElseThrow();
        assertThat(authority.isCurrent(event)).isTrue();
        confirm(p);
        assertThat(authority.isCurrent(event)).isTrue();
        review(p, p.records().getFirst(), "CONFIRMED", 200);
        resolve(p, "ACCEPT", 200);
        assertThat(authority.isCurrent(event)).isFalse();
    }
}
