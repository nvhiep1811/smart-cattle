package com.smartcattle.core_service.domain.geo.policy;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.util.Locale;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
public class CountryCodePolicy {
    private static final Set<String> ISO_COUNTRIES = Set.of(Locale.getISOCountries());

    public String requireKnown(String code) {
        if (code == null || !ISO_COUNTRIES.contains(code)) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Unknown country code");
        }
        return code;
    }

    public String displayName(String code) {
        if (code == null) return "Chưa xác định";
        String name = Locale.of("", code).getDisplayCountry(Locale.ENGLISH);
        return name.isBlank() ? code : name;
    }
}
