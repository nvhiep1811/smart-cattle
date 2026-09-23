package com.smartcattle.core_service.domain.platform.farm;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@PreAuthorize("hasRole('SUPER_ADMIN')")
@Transactional(readOnly = true)
public class PlatformFarmService {
    private final PlatformFarmRepository repository;
    private static final Set<String> STATUSES = Set.of("ACTIVE", "SUSPENDED", "CLOSED");

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<PlatformFarmView> list(String query, String status, int page, int size) {
        PageResponse.validate(page, size);
        if (query != null && query.length() > 150) throw new AppException(ErrorCode.INVALID_INPUT);
        String search = query == null ? "" : query.strip();
        String state = status == null ? "" : status;
        if (!state.isEmpty() && !STATUSES.contains(state)) throw new AppException(ErrorCode.INVALID_INPUT);
        return PageResponse.of(repository.list(search, state, size, (long) page * size), page, size,
                repository.count(search, state));
    }

    public PlatformFarmView get(UUID id) {
        return repository.find(id).orElseThrow(PlatformFarmNotFoundException::new);
    }
}
