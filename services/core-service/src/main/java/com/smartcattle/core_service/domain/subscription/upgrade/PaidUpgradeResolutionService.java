package com.smartcattle.core_service.domain.subscription.upgrade;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.farm.api.FarmBillingAccess;
import com.smartcattle.core_service.domain.subscription.api.PaymentResolutionOperatorAuthority;
import com.smartcattle.core_service.domain.subscription.upgrade.PaidUpgradeResolutionDtos.Choose;
import com.smartcattle.core_service.domain.subscription.upgrade.PaidUpgradeResolutionDtos.Choice;
import com.smartcattle.core_service.domain.subscription.upgrade.PaidUpgradeResolutionDtos.ChoiceReceipt;
import com.smartcattle.core_service.domain.subscription.upgrade.PaidUpgradeResolutionDtos.Confirm;
import com.smartcattle.core_service.domain.subscription.upgrade.PaidUpgradeResolutionDtos.Outcome;
import com.smartcattle.core_service.domain.subscription.upgrade.PaidUpgradeResolutionDtos.OutcomeReceipt;
import com.smartcattle.core_service.domain.subscription.upgrade.PaidUpgradeResolutionDtos.RecordRefund;
import com.smartcattle.core_service.domain.subscription.upgrade.PaidUpgradeResolutionDtos.State;
import com.smartcattle.core_service.domain.subscription.upgrade.PaidUpgradeResolutionDtos.View;
import com.smartcattle.core_service.domain.subscription.upgrade.PaidUpgradeResolutionRepository.Parent;
import com.smartcattle.core_service.domain.subscription.upgrade.PaidUpgradeResolutionRepository.Source;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Paid but unapplied funds only. A customer choice is not an operator decision. */
@Service
@RequiredArgsConstructor
public class PaidUpgradeResolutionService {
    private final FarmBillingAccess access;
    private final PaidUpgradeResolutionRepository repository;
    private final SubscriptionUpgradeProperties properties;
    private final PaymentResolutionOperatorAuthority operators;
    private final SubscriptionCreditLedgerRepository credits;
    private final UpgradeQuoteRepository quotes;
    private final CreditResolutionEligibility creditEligibility;

    private static final int CONFIRM_CHOICE = 1;
    private static final int RECORD_EXTERNAL_REFUND = 2;

    @Transactional
    public ChoiceReceipt request(UUID farm, UUID order, String key, Choose request) {
        UUID actor = access.lockForPaymentResolution(farm);
        if (order == null || !validKey(key) || request == null || request.choice() == null
                || request.expectedVersion() == null || request.expectedVersion() < 0 || request.reason() == null
                || request.reason().isBlank() || request.reason().length() > 500) throw new AppException(ErrorCode.INVALID_INPUT);
        String reason = request.reason().strip();
        String fingerprint = hash(farm + ":" + order + ":" + actor + ":" + request.expectedVersion() + ":" + request.choice() + ":" + reason);
        var replay = repository.replay(farm, actor, key);
        if (replay.isPresent()) {
            if (!replay.get().fingerprint().equals(fingerprint)) throw conflict();
            return replay.get().receipt();
        }
        if (!properties.enabled()) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        var source = repository.lockSource(farm, order).orElseThrow(PaidUpgradeResolutionService::conflict);
        Instant usableUntil = request.choice() == Choice.FARM_CREDIT ? creditEligibility.requireUsable(farm) : null;
        String sourceFingerprint = sourceFingerprint(farm, source);
        var parent = repository.parent(farm, order).orElse(null);
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        UUID id;
        long version;
        if (parent == null) {
            if (request.expectedVersion() != 0) throw conflict();
            id = UUID.randomUUID(); version = 1;
            repository.create(id, farm, source, sourceFingerprint, now);
        } else {
            if (!"REQUESTED".equals(parent.state()) || !parent.fingerprint().equals(sourceFingerprint) || parent.version() != request.expectedVersion()) throw conflict();
            id = parent.id(); version = Math.addExact(parent.version(), 1);
            repository.advance(id, parent.version());
        }
        var receipt = new ChoiceReceipt(id, farm, order, version, request.choice(), source.paidVnd(), now);
        repository.choice(receipt, actor, key, fingerprint, reason);
        repository.fenceRecovery(order);
        access.requireForPaymentResolution(farm);
        if (usableUntil != null) creditEligibility.requireNotExpired(usableUntil);
        return receipt;
    }

    @Transactional(readOnly = true)
    public View status(UUID farm, UUID order) {
        access.requireForPaymentResolution(farm);
        var existing = repository.view(farm, order);
        if (existing.isPresent()) return existing.get();
        if (!properties.enabled()) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        var source = repository.eligibleSource(farm, order).orElseThrow(PaidUpgradeResolutionService::conflict);
        return new View(null, farm, order, 0, null, State.ELIGIBLE, source.paidVnd());
    }

    @PreAuthorize("hasRole('SUPER_ADMIN')")
    @Transactional
    public List<View> operatorQueue(int limit, int offset) {
        if (limit < 1 || limit > 100 || offset < 0 || offset > 10000) throw new AppException(ErrorCode.INVALID_INPUT);
        operators.lockCurrentOperator();
        return repository.awaitingOperators(limit, offset);
    }

    @PreAuthorize("hasRole('SUPER_ADMIN')")
    @Transactional
    public OutcomeReceipt confirm(UUID farm, UUID order, String key, Confirm request) {
        if (request == null || request.choice() == null || !request.reconciledAndUndisputed()
                || request.reason() == null || request.reason().isBlank() || request.reason().length() > 500) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        var outcome = request.choice() == Choice.FARM_CREDIT ? Outcome.CREDITED : Outcome.REFUND_APPROVED;
        return operatorAction(farm, order, key, request.expectedVersion(), request.choice(), outcome,
                request.evidenceReference(), request.reason().strip());
    }

    @PreAuthorize("hasRole('SUPER_ADMIN')")
    @Transactional
    public OutcomeReceipt recordRefund(UUID farm, UUID order, String key, RecordRefund request) {
        if (request == null || !request.transferVerified()) throw new AppException(ErrorCode.INVALID_INPUT);
        return operatorAction(farm, order, key, request.expectedVersion(), Choice.MANUAL_REFUND, Outcome.REFUND_RECORDED,
                request.transferReference(), null);
    }

    private OutcomeReceipt operatorAction(UUID farm, UUID order, String key, Long version, Choice choice,
                                         Outcome outcome, String reference, String reason) {
        if (farm == null || order == null || !validKey(key) || version == null || version <= 0
                || reference == null || !reference.matches("[A-Za-z0-9._:-]{3,120}")) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        int step = outcome == Outcome.REFUND_RECORDED ? RECORD_EXTERNAL_REFUND : CONFIRM_CHOICE;
        repository.lockOrderScope(farm, order);
        var parent = repository.parent(farm, order).orElse(null);
        var previous = repository.action(farm, order, step).orElse(null);
        var source = previous == null && parent != null ? repository.lockSource(farm, order).orElse(null) : null;
        Instant usableUntil = previous == null && outcome == Outcome.CREDITED && source != null
                ? creditEligibility.requireUsable(farm) : null;
        UUID actor = operators.lockCurrentOperator();
        String fingerprint = hash(actor + ":" + hash(key) + ":" + version + ":" + outcome + ":"
                + hash(reference) + ":" + hash(reason == null ? "" : reason));
        if (previous != null) {
            if (!previous.fingerprint().equals(fingerprint)) throw conflict();
            return previous.receipt();
        }
        if (!properties.enabled()) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        String requiredState = step == RECORD_EXTERNAL_REFUND ? "REFUND_APPROVED" : "REQUESTED";
        if (source == null || parent == null || !requiredState.equals(parent.state()) || parent.version() != version
                || repository.currentChoice(parent) != choice || !parent.fingerprint().equals(sourceFingerprint(farm, source))) {
            throw conflict();
        }
        UUID creditEntry = outcome == Outcome.CREDITED
                ? creditResolvedPayment(farm, parent, source, usableUntil) : null;
        var receipt = new OutcomeReceipt(parent.id(), farm, order, parent.version(), choice, outcome, source.paidVnd(),
                Instant.now().truncatedTo(ChronoUnit.MICROS));
        if (!repository.record(receipt, step, actor, key, fingerprint, reference, reason, creditEntry)) throw conflict();
        repository.transition(parent, outcome);
        if (outcome != Outcome.REFUND_APPROVED) finishWithoutApplication(farm, parent, source);
        return receipt;
    }

    private UUID creditResolvedPayment(UUID farm, Parent parent, Source source, Instant usableUntil) {
        creditEligibility.requireNotExpired(usableUntil);
        return credits.creditResolvedPayment(farm, parent.id(), parent.fingerprint(), source.paidVnd());
    }

    private void finishWithoutApplication(UUID farm, Parent parent, Source source) {
        var quote = quotes.lock(farm, parent.quoteId()).orElseThrow(PaidUpgradeResolutionService::conflict);
        credits.release(farm, parent.quoteId(), quote.fingerprint());
        repository.finishWithoutApplication(farm, source);
    }

    private static boolean validKey(String key) {
        return key != null && key.matches("[A-Za-z0-9._:-]{1,128}");
    }

    private static String sourceFingerprint(UUID farm, Source source) {
        return hash(farm + ":" + source.orderId() + ":" + source.quoteId() + ":" + source.settlementId()
                + ":" + source.eventId() + ":" + source.paidVnd() + ":VND:" + source.eventHash());
    }
    private static String hash(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
    private static AppException conflict() { return new AppException(ErrorCode.CONFLICT, "Paid upgrade resolution is unavailable or changed; reload before choosing"); }
}
