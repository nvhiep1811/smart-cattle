package com.smartcattle.core_service.config.properties;

import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BarnPurpose;
import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Suggested floor area per head (m²) by barn purpose, under app.barns.area-per-head.*: the whole barn floor, feeding
 * and loafing space included. Defaults follow the Red Tractor Beef & Lamb Standards (2020, Appendix HF.f, solid floor
 * "total" column) at each purpose's typical liveweight, never below TCVN 9121:2012 §2.2 (adults 4–5 m², young stock
 * 2–4 m²); isolation adds 50% to a fattening pen (MLA Feedlot Design Manual, ch. 36). Sources in docs/api/barn-overview.md.
 */
@ConfigurationProperties("app.barns")
public record BarnAreaProperties(Map<BarnPurpose, BigDecimal> areaPerHead) {
    private static final Map<BarnPurpose, BigDecimal> DEFAULTS = Map.of(
            BarnPurpose.FATTENING, new BigDecimal("5"),       // 400–499 kg: 4.9, raised to TCVN's 5 for adults
            BarnPurpose.YOUNG_STOCK, new BigDecimal("3.95"),  // 300–399 kg
            BarnPurpose.WEANED_CALF, new BigDecimal("2.4"),   // calves 140–200 kg
            BarnPurpose.BREEDING, new BigDecimal("5.85"),     // suckler cow 500 kg
            BarnPurpose.PRE_SALE, new BigDecimal("5.85"),     // finishing 500–599 kg
            BarnPurpose.ISOLATION, new BigDecimal("7.5"),     // fattening + 50%
            BarnPurpose.OTHER, new BigDecimal("5"));          // TCVN adult minimum

    public BarnAreaProperties {
        var merged = new EnumMap<BarnPurpose, BigDecimal>(DEFAULTS);
        if (areaPerHead != null) merged.putAll(areaPerHead);
        merged.values().forEach(v -> {
            if (v == null || v.signum() <= 0) throw new IllegalArgumentException("app.barns.area-per-head values must be positive");
        });
        areaPerHead = Map.copyOf(merged);
    }
}
