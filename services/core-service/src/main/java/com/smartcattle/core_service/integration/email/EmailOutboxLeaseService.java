package com.smartcattle.core_service.integration.email;

import com.smartcattle.core_service.integration.email.EmailOutboxClaimService.ClaimedEmail;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Producer-owned lease operations; notification consumers never own email-outbox SQL. */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class EmailOutboxLeaseService {
    private final JdbcTemplate jdbc;
    public enum Cancellation { REVOKED, NO_VERIFIED_EMAIL, EXPIRED, UNBOUND }
    public enum State { PENDING, SENDING, SENT, DEAD, CANCELED }
    public record Result(State state, String errorCode) { }
    public record Window(Instant leasedUntil, Instant expiresAt) {
        public boolean liveAt(Instant at) { return leasedUntil != null && leasedUntil.isAfter(at); }
    }

    public Optional<Window> lock(ClaimedEmail claim) {
        return jdbc.query("""
                SELECT leased_until,expires_at FROM email_outbox WHERE id=? AND status='SENDING' AND lease_token=?
                  AND recipient=? AND template_id=? FOR UPDATE
                """, (r, n) -> new Window(r.getTimestamp("leased_until").toInstant(),
                        r.getTimestamp("expires_at") == null ? null : r.getTimestamp("expires_at").toInstant()),
                claim.id(), claim.leaseToken(), claim.recipient(), claim.template().name()).stream().findFirst();
    }
    public Optional<Result> result(UUID id) {
        return jdbc.query("SELECT status,error_code FROM email_outbox WHERE id=?", (r, n) ->
                new Result(State.valueOf(r.getString("status")), r.getString("error_code")), id).stream().findFirst();
    }
    public void cancel(ClaimedEmail claim, Instant at, Cancellation reason) {
        jdbc.update("""
                UPDATE email_outbox SET status='CANCELED',secret_payload=null,lease_token=null,leased_until=null,
                    error_code=?,updated_at=? WHERE id=? AND status='SENDING' AND lease_token=? AND leased_until>?
                """, "EMAIL_NOTIFICATION_" + reason.name(), Timestamp.from(at), claim.id(), claim.leaseToken(), Timestamp.from(at));
    }
    public void defer(ClaimedEmail claim, Instant at, Instant next) {
        jdbc.update("""
                UPDATE email_outbox SET status='PENDING',next_attempt_at=?,updated_at=?,lease_token=null,leased_until=null,
                    attempts=greatest(attempts-1,0) WHERE id=? AND status='SENDING' AND lease_token=? AND leased_until>?
                """, Timestamp.from(next), Timestamp.from(at), claim.id(), claim.leaseToken(), Timestamp.from(at));
    }
}
