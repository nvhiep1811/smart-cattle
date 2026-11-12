package com.smartcattle.core_service.domain.subscription.upgrade;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Internal bookkeeping only. Quote/settlement services own authority and recognized-value calculation. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class SubscriptionCreditLedgerRepository {
    private final JdbcTemplate jdbc;

    record Balance(long totalVnd, long reservedVnd, long version) {
        long availableVnd() { return totalVnd - reservedVnd; }
    }
    record Reservation(UUID id, String fingerprint, long amount, String status, Instant expiresAt) { }
    private record Entry(UUID id, String fingerprint, String kind, long delta, UUID source, UUID reservation, UUID reverses) { }

    Balance balance(UUID farm) {
        requireTransaction();
        if (farm == null || jdbc.query("SELECT id FROM farms WHERE id=? FOR UPDATE",
                (row, n) -> row.getObject(1, UUID.class), farm).isEmpty()) throw conflict();
        jdbc.update("INSERT INTO subscription_credit_accounts(farm_id) VALUES (?) ON CONFLICT DO NOTHING", farm);
        return jdbc.queryForObject("SELECT * FROM subscription_credit_accounts WHERE farm_id=? FOR UPDATE",
                (row, n) -> new Balance(row.getLong("balance_vnd"), row.getLong("reserved_vnd"), row.getLong("version")), farm);
    }

    UUID credit(UUID farm, String key, String fingerprint, UUID sourceTerm, long amount) {
        validate(key, fingerprint);
        if (sourceTerm == null || amount < 0) throw new IllegalArgumentException("Invalid conversion");
        Balance account = balance(farm);
        Entry existing = entry(farm, key);
        if (existing != null) return replay(existing, fingerprint, "CONVERSION", amount, sourceTerm, null, null);
        if (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM farm_entitlement_terms WHERE id=? AND farm_id=?)",
                Boolean.class, sourceTerm, farm))
                || Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM subscription_credit_journal WHERE source_term_id=?)",
                Boolean.class, sourceTerm))) throw conflict();
        long next = Math.addExact(account.totalVnd(), amount);
        UUID id = append(farm, key, fingerprint, "CONVERSION", amount, sourceTerm, null, null);
        update(farm, next, account.reservedVnd());
        return id;
    }

    /** Reconciled cash, bound to this resolution and exact amount by a unique composite FK. */
    UUID creditResolvedPayment(UUID farm, UUID resolution, String fingerprint, long amount) {
        String key = "paid-resolution:" + resolution;
        validate(key, fingerprint);
        if (resolution == null || amount <= 0) throw new IllegalArgumentException("Invalid resolved payment");
        Balance account = balance(farm);
        if (amount > UpgradeProration.MAX_SAFE_PUBLIC_VND - account.totalVnd()) throw conflict();
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO subscription_credit_journal(id,farm_id,idempotency_key,request_fingerprint,kind,delta_vnd,payment_resolution_id)
                VALUES (?,?,?,?,'PAID_RESOLUTION',?,?)
                """, id, farm, key, fingerprint, amount, resolution);
        update(farm, account.totalVnd() + amount, account.reservedVnd());
        return id;
    }

    Reservation reserve(UUID farm, UUID quote, String fingerprint, long amount, Instant expiry) {
        validate("reservation", fingerprint);
        if (quote == null || amount < 0 || expiry == null) throw new IllegalArgumentException("Invalid reservation");
        expiry = expiry.truncatedTo(ChronoUnit.MICROS);
        Balance account = balance(farm);
        Reservation existing = reservation(farm, quote);
        if (existing != null) {
            if (!existing.fingerprint().equals(fingerprint) || existing.amount() != amount
                    || !existing.expiresAt().equals(expiry)) throw conflict();
            return existing;
        }
        Instant now = jdbc.queryForObject("SELECT CURRENT_TIMESTAMP", Timestamp.class).toInstant();
        if (!expiry.isAfter(now) || amount > account.availableVnd()) throw conflict();
        jdbc.update("""
                INSERT INTO subscription_credit_reservations(id,farm_id,request_fingerprint,amount_vnd,expires_at)
                VALUES (?,?,?,?,?)
                """, quote, farm, fingerprint, amount, Timestamp.from(expiry));
        update(farm, account.totalVnd(), Math.addExact(account.reservedVnd(), amount));
        return new Reservation(quote, fingerprint, amount, "HELD", expiry);
    }

    UUID consume(UUID farm, UUID quote, String fingerprint) {
        return consumeConverted(farm, quote, fingerprint, 0, null);
    }

    boolean held(UUID farm,UUID quote,String fingerprint,long amount,Instant expiry) {
        balance(farm);
        Reservation current=reservation(farm,quote);
        return current!=null && "HELD".equals(current.status()) && current.fingerprint().equals(fingerprint)
                && current.amount()==amount && current.expiresAt().equals(expiry);
    }

    /** Generated credit is posted in the same transaction; never take another quote's held funds. */
    UUID consumeConverted(UUID farm, UUID quote, String fingerprint, long generatedApplied, Long expectedHeld) {
        validate("consumption", fingerprint);
        if (generatedApplied < 0) throw new IllegalArgumentException("Invalid generated credit charge");
        Balance account = balance(farm);
        Reservation reservation = requireReservation(farm, quote, fingerprint);
        if (expectedHeld != null && reservation.amount()!=expectedHeld) throw conflict();
        long total = Math.addExact(reservation.amount(), generatedApplied);
        String key = "consume:" + quote;
        if ("CONSUMED".equals(reservation.status())) {
            Entry existing = entry(farm, key);
            if (existing == null) throw conflict();
            return replay(existing, fingerprint, "CHARGE", -total, null, quote, null);
        }
        if (!"HELD".equals(reservation.status()) || generatedApplied>account.availableVnd()) throw conflict();
        UUID id = append(farm, key, fingerprint, "CHARGE", -total, null, quote, null);
        update(farm, account.totalVnd() - total, account.reservedVnd() - reservation.amount());
        resolve(farm, quote, "CONSUMED");
        return id;
    }

    void compensateDelay(UUID farm, UUID quote, String fingerprint, long amount) {
        if (quote == null || amount <= 0) throw new IllegalArgumentException("Invalid delay compensation");
        validate("delay", fingerprint);
        Balance account = balance(farm);
        String key = "delay:" + quote;
        Entry previous = entry(farm, key);
        if (previous != null) { replay(previous, fingerprint, "DELAY", amount, null, null, null); return; }
        long next = Math.addExact(account.totalVnd(), amount);
        jdbc.update("""
                INSERT INTO subscription_credit_journal(id,farm_id,idempotency_key,request_fingerprint,kind,delta_vnd,adjustment_quote_id)
                VALUES (?,?,?,?,'DELAY',?,?)
                """, UUID.randomUUID(), farm, key, fingerprint, amount, quote);
        update(farm, next, account.reservedVnd());
    }

    /** Caller first resolves provider ambiguity; a local expiry timer alone must not invoke this. */
    void release(UUID farm, UUID quote, String fingerprint) {
        validate("release", fingerprint);
        Balance account = balance(farm);
        Reservation reservation = requireReservation(farm, quote, fingerprint);
        if ("RELEASED".equals(reservation.status())) return;
        if (!"HELD".equals(reservation.status())) throw conflict();
        update(farm, account.totalVnd(), account.reservedVnd() - reservation.amount());
        resolve(farm, quote, "RELEASED");
    }

    UUID reverse(UUID farm, String key, String fingerprint, UUID originalId) {
        validate(key, fingerprint);
        Balance account = balance(farm);
        Entry original = jdbc.query("SELECT * FROM subscription_credit_journal WHERE id=? AND farm_id=?",
                (row, n) -> map(row), originalId, farm).stream().findFirst().orElseThrow(SubscriptionCreditLedgerRepository::conflict);
        if ("REVERSAL".equals(original.kind())) throw conflict();
        long delta = Math.negateExact(original.delta());
        Entry existing = entry(farm, key);
        if (existing != null) return replay(existing, fingerprint, "REVERSAL", delta, null, null, originalId);
        if (Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM subscription_credit_journal WHERE reverses_entry_id=?)",
                Boolean.class, originalId))) throw conflict();
        long next = Math.addExact(account.totalVnd(), delta);
        if (next < account.reservedVnd()) throw conflict();
        UUID id = append(farm, key, fingerprint, "REVERSAL", delta, null, null, originalId);
        update(farm, next, account.reservedVnd());
        return id;
    }

    private Reservation requireReservation(UUID farm, UUID quote, String fingerprint) {
        Reservation reservation = reservation(farm, quote);
        if (reservation == null || !reservation.fingerprint().equals(fingerprint)) throw conflict();
        return reservation;
    }

    private Reservation reservation(UUID farm, UUID quote) {
        return jdbc.query("SELECT * FROM subscription_credit_reservations WHERE id=? AND farm_id=? FOR UPDATE",
                (row, n) -> new Reservation(row.getObject("id", UUID.class), row.getString("request_fingerprint"),
                        row.getLong("amount_vnd"), row.getString("status"), row.getTimestamp("expires_at").toInstant()), quote, farm)
                .stream().findFirst().orElse(null);
    }

    private Entry entry(UUID farm, String key) {
        return jdbc.query("SELECT * FROM subscription_credit_journal WHERE farm_id=? AND idempotency_key=?",
                (row, n) -> map(row), farm, key).stream().findFirst().orElse(null);
    }

    private static Entry map(ResultSet row) throws SQLException {
        return new Entry(row.getObject("id", UUID.class), row.getString("request_fingerprint"), row.getString("kind"),
                row.getLong("delta_vnd"), row.getObject("source_term_id", UUID.class),
                row.getObject("reservation_id", UUID.class), row.getObject("reverses_entry_id", UUID.class));
    }

    private UUID replay(Entry existing, String fingerprint, String kind, long delta, UUID source, UUID reservation, UUID reverses) {
        if (!existing.fingerprint().equals(fingerprint) || !existing.kind().equals(kind) || existing.delta() != delta
                || !Objects.equals(existing.source(), source) || !Objects.equals(existing.reservation(), reservation)
                || !Objects.equals(existing.reverses(), reverses)) throw conflict();
        return existing.id();
    }

    private UUID append(UUID farm, String key, String fingerprint, String kind, long delta, UUID source, UUID reservation, UUID reverses) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO subscription_credit_journal(id,farm_id,idempotency_key,request_fingerprint,kind,delta_vnd,
                    source_term_id,reservation_id,reverses_entry_id) VALUES (?,?,?,?,?,?,?,?,?)
                """, id, farm, key, fingerprint, kind, delta, source, reservation, reverses);
        return id;
    }

    private void update(UUID farm, long total, long reserved) {
        jdbc.update("UPDATE subscription_credit_accounts SET balance_vnd=?,reserved_vnd=?,version=version+1 WHERE farm_id=?",
                total, reserved, farm);
    }

    private void resolve(UUID farm, UUID quote, String status) {
        jdbc.update("UPDATE subscription_credit_reservations SET status=?,resolved_at=CURRENT_TIMESTAMP WHERE id=? AND farm_id=?",
                status, quote, farm);
    }

    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Credit journal requires a caller transaction");
        }
    }

    private static void validate(String key, String fingerprint) {
        if (key == null || !key.matches("[A-Za-z0-9._:-]{1,128}")
                || fingerprint == null || !fingerprint.matches("[a-f0-9]{64}")) {
            throw new IllegalArgumentException("Invalid journal identity");
        }
    }

    private static AppException conflict() {
        return new AppException(ErrorCode.CONFLICT, "Credit operation is unavailable or no longer matches");
    }
}
