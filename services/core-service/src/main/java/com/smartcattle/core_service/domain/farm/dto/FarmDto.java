package com.smartcattle.core_service.domain.farm.dto;

import com.smartcattle.core_service.domain.farm.entity.Farm;
import java.time.Instant;
import java.util.UUID;

public record FarmDto(UUID id, String name, String address, Farm.Status status, Instant createdAt,
                      String provinceCode, String countryCode) {
    public static FarmDto from(Farm farm) {
        return new FarmDto(farm.getId(), farm.getName(), farm.getAddress(), farm.getStatus(),
                farm.getCreatedAt(), farm.getProvinceCode(), farm.getCountryCode());
    }
}
