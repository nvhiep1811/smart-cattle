package com.smartcattle.core_service.domain.farm.service;

import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.farm.dto.FarmDto;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;

@Service @RequiredArgsConstructor
public class FarmService {
    private final TenantAccessPolicy access;
    @Transactional(readOnly = true)
    public FarmDto get(UUID farmId) { return FarmDto.from(access.require(farmId, false).getFarm()); }
    @Transactional
    public FarmDto rename(UUID farmId, String name) {
        var farm = access.require(farmId, true).getFarm();
        farm.setName(name.trim());
        return FarmDto.from(farm);
    }
}
