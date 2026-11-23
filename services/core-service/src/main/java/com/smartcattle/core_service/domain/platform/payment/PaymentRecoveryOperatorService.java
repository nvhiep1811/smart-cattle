package com.smartcattle.core_service.domain.platform.payment;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.platform.account.PlatformAccountRepository;
import com.smartcattle.core_service.domain.subscription.dto.PaymentRecoveryDtos.Kind;
import com.smartcattle.core_service.domain.subscription.dto.PaymentRecoveryDtos.Parked;
import com.smartcattle.core_service.domain.subscription.dto.PaymentRecoveryDtos.EventException;
import com.smartcattle.core_service.domain.subscription.repository.PaymentRecoveryRepository;
import com.smartcattle.core_service.domain.subscription.repository.PaymentSettlementRepository;
import com.smartcattle.core_service.domain.auth.api.PlatformAdministratorAuthority;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Requeue automation only; this never edits paid amounts, policies, evidence, entitlements or purchase locks. */
@Service
@RequiredArgsConstructor
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class PaymentRecoveryOperatorService {
    private final PaymentRecoveryRepository recovery;
    private final PlatformAccountRepository accounts;
    private final PaymentSettlementRepository payments;
    private final PlatformAdministratorAuthority authority;

    @Transactional(readOnly = true)
    public List<EventException> events(int limit,int offset) {
        if (limit<1 || limit>100 || offset<0 || offset>10000) throw new AppException(ErrorCode.INVALID_INPUT);
        requireCurrentOperator(false);
        return payments.reconciliationEvents(limit,offset);
    }

    @Transactional(readOnly = true)
    public List<Parked> parked(Kind kind, int limit) {
        if (kind == null || limit < 1 || limit > 100) throw new AppException(ErrorCode.INVALID_INPUT);
        requireCurrentOperator(false);
        return recovery.parked(kind, limit);
    }

    @Transactional
    public void requeue(Kind kind, UUID orderId, long expectedVersion, String reason) {
        if (kind == null || orderId == null || expectedVersion < 0 || reason == null || reason.isBlank() || reason.length() > 500) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        var candidate = recovery.find(kind, orderId).orElseThrow(() -> new AppException(ErrorCode.SUBSCRIPTION_ORDER_NOT_FOUND));
        recovery.lockOrder(candidate);
        var attempt = recovery.lockAttempt(candidate);
        // Keep farm -> order -> ordered user lock ordering used by platform administration.
        UUID actor = requireCurrentOperator(true);
        if (kind == Kind.SETTLEMENT && !payments.resumeOrdinaryReconciliation(candidate.eventId())) {
            throw new AppException(ErrorCode.CONFLICT, "Payment requires an explicit resolution or is not eligible for reapplication");
        }
        if (!"OPERATOR_NEEDED".equals(attempt.state()) || attempt.version() != expectedVersion
                || !recovery.requeue(candidate, expectedVersion, attempt.count(), actor, reason.strip())) {
            throw new AppException(ErrorCode.CONFLICT, "Payment recovery state changed; reload before retrying");
        }
    }

    private UUID requireCurrentOperator(boolean lock) {
        if (lock) return authority.lockCurrentAdministrator();
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof User actor) || !actor.isEnabled()) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        var current = accounts.get(actor.getId());
        if (!current.enabled() || !"SUPER_ADMIN".equals(current.platformRole())) throw new AppException(ErrorCode.FORBIDDEN);
        return actor.getId();
    }
}
