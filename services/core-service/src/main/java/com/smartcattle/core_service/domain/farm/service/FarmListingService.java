package com.smartcattle.core_service.domain.farm.service;

import com.smartcattle.core_service.common.exception.*;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.farm.dto.FarmDto;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class FarmListingService {
    private final JdbcTemplate jdbc;
    private final TenantAccessPolicy access;
    @Transactional(readOnly=true)
    public PageResponse<FarmDto> list(int page,int size) {
        PageResponse.validate(page,size);
        var auth=SecurityContextHolder.getContext().getAuthentication();
        if(auth==null || !auth.isAuthenticated() || !(auth.getPrincipal() instanceof User user) || !user.isEnabled())
            throw new AppException(ErrorCode.UNAUTHORIZED);
        String from=" FROM farm_memberships m JOIN farms f ON f.id=m.farm_id WHERE m.user_id=? AND m.status='ACTIVE' AND f.status='ACTIVE'";
        long total=jdbc.queryForObject("SELECT count(*)"+from,Long.class,user.getId());
        var ids=jdbc.query("SELECT f.id"+from+" ORDER BY f.created_at,f.id LIMIT ? OFFSET ?",(r,n)->r.getObject(1,UUID.class),user.getId(),size,(long)page*size);
        return PageResponse.of(ids.stream().map(id->FarmDto.from(access.require(id,false).getFarm())).toList(),page,size,total);
    }
}
