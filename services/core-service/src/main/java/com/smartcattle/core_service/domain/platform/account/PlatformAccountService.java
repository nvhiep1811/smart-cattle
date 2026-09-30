package com.smartcattle.core_service.domain.platform.account;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.auth.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
@RequiredArgsConstructor
@PreAuthorize("hasRole('SUPER_ADMIN')")
@Transactional(readOnly = true)
public class PlatformAccountService {
    private final PlatformAccountRepository accounts;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<PlatformAccountView> list(String query, Boolean enabled, int page, int size) {
        PageResponse.validate(page, size);
        if (query != null && query.length() > 150) throw new AppException(ErrorCode.INVALID_INPUT);
        String search = query == null ? "" : query.strip();
        return PageResponse.of(accounts.list(search, enabled, size, (long) page * size), page, size,
                accounts.count(search, enabled));
    }

    public PlatformAccountView get(UUID id) { return accounts.get(id); }

    @Transactional
    public PlatformAccountView changeStatus(UUID id, ChangeAccountStatusRequest request) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof User actor)) {
            throw new AppException(ErrorCode.FORBIDDEN);
        }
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
        accounts.change(target, request, actor.getId());
        return accounts.get(id);
    }
}
