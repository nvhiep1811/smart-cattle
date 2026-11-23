package com.smartcattle.core_service.integration.email;

import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.service.AuthEmailNotices;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = {
        "app.email.outbox.delivery-enabled=false",
        "spring.flyway.default-schema=phase_email_notice_atomic_verify",
        "spring.jpa.properties.hibernate.default_schema=phase_email_notice_atomic_verify",
        "spring.datasource.hikari.schema=phase_email_notice_atomic_verify"
})
class EmailSecurityNoticeIntegrationTest {
    @Autowired AuthEmailNotices notices;
    @Autowired EmailPostCommitPublisher publisher;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;

    private UUID userId;
    private String recipient;
    private User user;

    @BeforeEach
    void createUser() {
        userId = UUID.randomUUID();
        recipient = "notice-" + userId + "@example.test";
        jdbc.update("INSERT INTO users(id,username,email,password,token_version) VALUES (?,?,?,?,0)",
                userId, "notice-" + userId, recipient, "fixture-password-hash");
        user = User.builder().id(userId).email(recipient).emailVerified(true).build();
    }

    @AfterEach
    void removeFixtures() {
        jdbc.execute("DROP TRIGGER IF EXISTS reject_security_notice ON email_outbox");
        jdbc.update("DELETE FROM email_outbox WHERE recipient=?", recipient);
        jdbc.update("DELETE FROM users WHERE id=?", userId);
    }

    @Test
    void committedSecurityMutationAlreadyContainsItsNoticeBeforeCommit() {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            changeSecurityState();
            notices.securityEvent(user, "PASSWORD_CHANGED");
            assertThat(noticeCount()).as("durable intent belongs to the business transaction").isEqualTo(1);

            TransactionTemplate observer = new TransactionTemplate(transactions);
            observer.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            Integer visible = observer.execute(ignored -> noticeCount());
            assertThat(visible)
                    .as("workers cannot see uncommitted security notices").isZero();
        });

        assertThat(tokenVersion()).isEqualTo(1);
        assertThat(noticeCount()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM email_outbox WHERE recipient=?", String.class, recipient))
                .isEqualTo("PENDING");
    }

    @Test
    void noticeFollowsTheLanguageTheRecipientPickedInTheApps() {
        new TransactionTemplate(transactions).executeWithoutResult(status ->
                notices.securityEvent(user, "PASSWORD_CHANGED"));
        assertThat(noticeLocale()).as("no choice yet: the deployment default").isEqualTo("vi");

        jdbc.update("DELETE FROM email_outbox WHERE recipient=?", recipient);
        jdbc.update("UPDATE users SET locale='en' WHERE id=?", userId);
        new TransactionTemplate(transactions).executeWithoutResult(status ->
                notices.securityEvent(user, "PASSWORD_CHANGED"));
        assertThat(noticeLocale()).isEqualTo("en");
    }

    private String noticeLocale() {
        return jdbc.queryForObject("SELECT locale FROM email_outbox WHERE recipient=?", String.class, recipient);
    }

    @Test
    void businessRollbackDiscardsBothSecurityMutationAndNotice() {
        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
            changeSecurityState();
            notices.securityEvent(user, "PASSKEY_REMOVED");
            throw new IllegalStateException("business fixture rollback");
        })).isInstanceOf(IllegalStateException.class).hasMessage("business fixture rollback");

        assertThat(tokenVersion()).isZero();
        assertThat(noticeCount()).isZero();
    }

    @Test
    void commitTimeDatabaseFailureDiscardsAlreadyPersistedNotice() {
        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.execute("""
                    CREATE TEMPORARY TABLE email_notice_commit_probe (
                        user_id UUID REFERENCES users(id) DEFERRABLE INITIALLY DEFERRED
                    ) ON COMMIT DROP
                    """);
            changeSecurityState();
            notices.passwordReset(user);
            assertThat(noticeCount()).isEqualTo(1);
            // The deferred FK fails only when the transaction manager commits, after publish returned.
            jdbc.update("INSERT INTO email_notice_commit_probe(user_id) VALUES (?)", UUID.randomUUID());
        })).isInstanceOf(RuntimeException.class);

        assertThat(tokenVersion()).isZero();
        assertThat(noticeCount()).isZero();
    }

    @Test
    void noticeInsertFailureCannotSilentlyCommitSecurityMutation() {
        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
            // Transaction-local test fixture: rollback also removes the trigger and function.
            jdbc.execute("""
                    CREATE OR REPLACE FUNCTION pg_temp.reject_security_notice() RETURNS trigger LANGUAGE plpgsql AS $$
                    BEGIN
                        RAISE EXCEPTION USING ERRCODE='23514', MESSAGE='notice persistence fixture failure';
                    END $$
                    """);
            jdbc.execute("""
                    CREATE TRIGGER reject_security_notice BEFORE INSERT ON email_outbox
                    FOR EACH ROW EXECUTE FUNCTION pg_temp.reject_security_notice()
                    """);
            changeSecurityState();
            notices.securityEvent(user, "PASSKEY_ADDED");
        })).isInstanceOf(RuntimeException.class).hasStackTraceContaining("notice persistence fixture failure");

        assertThat(tokenVersion()).isZero();
        assertThat(noticeCount()).isZero();
    }

    @Test
    void unverifiedAccountsSkipSecurityNoticeButStillReceivePasswordResetNotice() {
        user.setEmailVerified(false);
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            notices.securityEvent(user, "PASSWORD_CHANGED");
            assertThat(noticeCount()).isZero();
            notices.passwordReset(user);
            assertThat(noticeCount()).isEqualTo(1);
        });
        assertThat(jdbc.queryForObject("SELECT template_id FROM email_outbox WHERE recipient=?", String.class, recipient))
                .isEqualTo("PASSWORD_RESET_NOTICE");
    }

    @Test
    void noticeWithoutBusinessTransactionIsRejected() {
        assertThatThrownBy(() -> publisher.publish("notice-outside:" + userId,
                new EmailTemplateRequest(EmailTemplate.PASSWORD_RESET_NOTICE, recipient, Locale.ENGLISH,
                        Map.of("supportUrl", "https://smartcattle.test/support"), Map.of(), null)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(noticeCount()).isZero();
    }

    private void changeSecurityState() {
        jdbc.update("UPDATE users SET token_version=token_version+1 WHERE id=?", userId);
    }

    private long tokenVersion() {
        return jdbc.queryForObject("SELECT token_version FROM users WHERE id=?", Long.class, userId);
    }

    private int noticeCount() {
        return jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE recipient=?", Integer.class, recipient);
    }
}
