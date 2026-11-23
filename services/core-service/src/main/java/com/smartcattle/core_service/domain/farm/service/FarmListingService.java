package com.smartcattle.core_service.domain.farm.service;

import com.smartcattle.core_service.common.exception.*;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.auth.api.AuthenticatedSessionOrigins;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.farm.dto.FarmDto;
import com.smartcattle.core_service.domain.farm.repository.FarmListingQueryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class FarmListingService {
    private final FarmListingQueryRepository listings;
    private final TenantAccessPolicy access;
    private final AuthenticatedSessionOrigins origins;
    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public PageResponse<FarmDto> list(int page,int size) {
        PageResponse.validate(page,size);
        var auth=SecurityContextHolder.getContext().getAuthentication();
        if(auth==null || !auth.isAuthenticated() || !(auth.getPrincipal() instanceof User user) || !user.isEnabled())
            throw new AppException(ErrorCode.UNAUTHORIZED);
        var origin=origins.current();
        long total=listings.countActiveForUser(origin);
        var ids=listings.findActiveIdsForUser(origin,size,(long)page*size);
        return PageResponse.of(ids.stream().map(id->FarmDto.from(access.require(id,false).getFarm())).toList(),page,size,total);
    }
}
