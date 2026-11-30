package com.smartcattle.core_service.domain.platform.account;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capacity;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementUsageRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionFeatureGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;
import java.time.Instant;

@Service
@RequiredArgsConstructor
@PreAuthorize("hasRole('SUPER_ADMIN')")
@Transactional(readOnly = true)
public class PlatformAccountService {
    private final PlatformAccountRepository accounts;
    private final SubscriptionFeatureGuard features;
    private final EntitlementUsageRepository usage;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<PlatformAccountView> list(String query, Boolean enabled, int page, int size) {
        return list(query, enabled, null, page, size);
    }

    /** {@code idleDays}: only accounts never active or not active in that many days (1–3650). */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<PlatformAccountView> list(String query, Boolean enabled, Integer idleDays, int page,
                                                  int size) {
        PageResponse.validate(page, size);
        if (query != null && query.length() > 150) throw new AppException(ErrorCode.INVALID_INPUT);
        if (idleDays != null && (idleDays < 1 || idleDays > 3650)) throw new AppException(ErrorCode.INVALID_INPUT);
        String search = query == null ? "" : query.strip();
        String pattern = "%" + search.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        return PageResponse.of(accounts.list(search, pattern, enabled, idleDays, size, (long) page * size), page,
                size, accounts.count(search, pattern, enabled, idleDays));
    }

    public PlatformAccountView get(UUID id) { return accounts.get(id); }

    /** The account's farms; 404 when the account does not exist. */
    public List<PlatformUserFarmView> farms(UUID id) {
        accounts.get(id);
        return accounts.farmsOf(id);
    }

    @Transactional
    public PlatformAccountView changeStatus(UUID id, ChangeAccountStatusRequest request) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof User actor)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        // Multi-farm accounts use one ordered farm-lock set, then the existing ordered actor/target locks.
        var workerFarms = usage.lockWorkerFarms(id, null);
        var locked = accounts.lockActorAndTarget(actor.getId(), id);
        var liveActor = locked.stream().filter(row -> row.id().equals(actor.getId()))
                .findFirst().orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN));
        if (!liveActor.enabled() || !"SUPER_ADMIN".equals(liveActor.platformRole())) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
        var target = locked.stream().filter(row -> row.id().equals(id))
                .findFirst().orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
        if ((!request.enabled() && id.equals(actor.getId())) || target.version() != request.expectedVersion()
                || target.enabled() == request.enabled()) {
            throw new AppException(ErrorCode.CONFLICT);
        }
        if (request.enabled()) {
            Instant at = Instant.now();
            for (UUID farm : workerFarms) {
                features.requireIncrease(farm, Capacity.WORKER_SEATS, usage.workerSeatIncreaseOnAccountEnable(farm, id, at));
            }
        }
        accounts.change(target, request, actor.getId());
        return accounts.get(id);
    }
}
