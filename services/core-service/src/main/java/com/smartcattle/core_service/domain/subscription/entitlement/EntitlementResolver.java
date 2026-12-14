package com.smartcattle.core_service.domain.subscription.entitlement;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EffectivePolicy;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyState;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class EntitlementResolver {
    private final JdbcTemplate jdbc;
    private final FarmOwnerLookup farmOwners;
    private final OwnerPlanTermRepository ownerTerms;

    public UUID ownerOf(UUID farm) {
        return farmOwners.ownerOf(farm);
    }

    public Optional<OwnerPlanTermRepository.OwnerTerm> ownerTermAt(UUID owner, Instant at) {
        return ownerTerms.accessAt(owner, at).map(OwnerPlanTermRepository.Access::term);
    }

    public static boolean usesOwnerTerm(EffectivePolicy policy) {
        if (policy.snapshot() == null) return false;
        int v = policy.snapshot().policy().schemaVersion();
        return v == 3 || v == 4;
    }

    // This read-only assessment may be handled nonblockingly in OBSERVE. The enforcing writer
    // still rolls back on its own denial; SQL/connection failures retain ordinary rollback semantics.
    @Transactional(readOnly = true, noRollbackFor = AppException.class)
    public EffectivePolicy resolve(UUID farm, Instant at) {
        if (farm == null || at == null) throw new AppException(ErrorCode.INVALID_INPUT);
        if (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM farms WHERE id=?)", Boolean.class, farm))) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        var access = ownerTerms.accessAt(farmOwners.ownerOf(farm), at)
                .orElseThrow(() -> new AppException(ErrorCode.SUBSCRIPTION_POLICY_UNAVAILABLE));
        var term = access.term();
        Instant end = access.phase() == OwnerPlanTermRepository.Phase.GRACE
                ? term.expiresAt().plus(OwnerPlanTermRepository.GRACE) : term.expiresAt();
        return new EffectivePolicy(farm, term.planId(), PolicyState.EXPLICIT, term.snapshot(),
                term.expiresAt() == null ? null : term.effectiveAt(), end);
    }
}
