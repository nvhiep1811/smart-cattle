package com.smartcattle.core_service.domain.farm.service;

import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.farm.dto.FarmDto;
import com.smartcattle.core_service.domain.geo.CountryCodePolicy;
import com.smartcattle.core_service.domain.geo.ProvinceService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;

@Service @RequiredArgsConstructor
public class FarmService {
    private final TenantAccessPolicy access;
    private final CountryCodePolicy countries;
    private final ProvinceService provinces;
    @Transactional(readOnly = true)
    public FarmDto get(UUID farmId) { return FarmDto.from(access.require(farmId, false).getFarm()); }
    @Transactional
    public FarmDto rename(UUID farmId, String name) {
        var farm = access.require(farmId, true).getFarm();
        farm.setName(name.trim());
        return FarmDto.from(farm);
    }
    @Transactional
    public FarmDto updateLocation(UUID farmId, boolean countryPresent, String countryCode,
                                  boolean provincePresent, String provinceCode) {
        var farm = access.require(farmId, true).getFarm();
        String nextCountry = countryPresent ? countries.requireKnown(countryCode) : farm.getCountryCode();
        String nextProvince = provincePresent ? provinces.requireKnown(provinceCode) : farm.getProvinceCode();
        if (nextProvince != null && nextCountry == null) nextCountry = "VN";
        if (nextProvince != null && !"VN".equals(nextCountry)) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Province requires country VN");
        }
        farm.setCountryCode(nextCountry);
        farm.setProvinceCode(nextProvince);
        return FarmDto.from(farm);
    }
}
