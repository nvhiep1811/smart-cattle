package com.smartcattle.core_service.config.properties;

import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BarnPurpose;
import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Suggested floor area per head (m²) by barn purpose, under app.barns.area-per-head.*. Purposes left out of
 * the configuration keep these defaults, which still need confirming with a livestock adviser.
 */
@ConfigurationProperties("app.barns")
public record BarnAreaProperties(Map<BarnPurpose, BigDecimal> areaPerHead) {
    private static final Map<BarnPurpose, BigDecimal> DEFAULTS = Map.of(
            BarnPurpose.FATTENING, new BigDecimal("4.5"),
            BarnPurpose.YOUNG_STOCK, new BigDecimal("3.5"),
            BarnPurpose.WEANED_CALF, new BigDecimal("2.5"),
            BarnPurpose.BREEDING, new BigDecimal("5"),
            BarnPurpose.PRE_SALE, new BigDecimal("4"),
            BarnPurpose.ISOLATION, new BigDecimal("6"),
            BarnPurpose.OTHER, new BigDecimal("4.5"));

    public BarnAreaProperties {
        var merged = new EnumMap<BarnPurpose, BigDecimal>(DEFAULTS);
        if (areaPerHead != null) merged.putAll(areaPerHead);
        merged.values().forEach(v -> {
            if (v == null || v.signum() <= 0) throw new IllegalArgumentException("app.barns.area-per-head values must be positive");
        });
        areaPerHead = Map.copyOf(merged);
    }
}
