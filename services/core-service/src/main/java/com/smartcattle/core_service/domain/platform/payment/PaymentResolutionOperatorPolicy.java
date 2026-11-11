package com.smartcattle.core_service.domain.platform.payment;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.api.ApplicationAccountAccess;
import com.smartcattle.core_service.domain.platform.account.PlatformAccountRepository;
import com.smartcattle.core_service.domain.subscription.api.PaymentResolutionOperatorAuthority;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class PaymentResolutionOperatorPolicy implements PaymentResolutionOperatorAuthority {
    private final ApplicationAccountAccess sessions;
    private final PlatformAccountRepository accounts;

    @Override
    public UUID lockCurrentOperator() {
        UUID actor = sessions.lockCurrent().userId();
        var account = accounts.get(actor); // Auth holds the account row lock until the decision commits.
        if (!account.enabled() || !"SUPER_ADMIN".equals(account.platformRole())) throw new AppException(ErrorCode.FORBIDDEN);
        return actor;
    }
}
