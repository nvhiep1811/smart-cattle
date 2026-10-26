package com.smartcattle.core_service.domain.farm.service;

import com.smartcattle.core_service.common.exception.*;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.farm.dto.FarmDto;
import com.smartcattle.core_service.domain.farm.repository.FarmListingQueryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class FarmListingService {
    private final FarmListingQueryRepository listings;
    private final TenantAccessPolicy access;
    @Transactional(readOnly=true)
    public PageResponse<FarmDto> list(int page,int size) {
        PageResponse.validate(page,size);
        var auth=SecurityContextHolder.getContext().getAuthentication();
        if(auth==null || !auth.isAuthenticated() || !(auth.getPrincipal() instanceof User user) || !user.isEnabled())
            throw new AppException(ErrorCode.UNAUTHORIZED);
        long total=listings.countActiveForUser(user.getId());
        var ids=listings.findActiveIdsForUser(user.getId(),size,(long)page*size);
        return PageResponse.of(ids.stream().map(id->FarmDto.from(access.require(id,false).getFarm())).toList(),page,size,total);
    }
}
