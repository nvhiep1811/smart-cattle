package com.smartcattle.core_service.domain.operations.healthcase;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Which old cases look like this one: shared symptom families (weighted), the same time of year, the same barn. */
class CaseSimilarityTest {
    static final UUID BARN_A = UUID.randomUUID(), BARN_B = UUID.randomUUID();

    @Test
    void readsSymptomFamiliesFromTheWorkersWords() {
        assertThat(CaseSimilarity.families("Sốt cao, bỏ ăn, thở nhanh.", new BigDecimal("40.6")))
                .containsExactlyInAnyOrder("FEVER", "APPETITE", "RESPIRATORY");
        assertThat(CaseSimilarity.families("Viêm da nổi cục.", null)).containsExactlyInAnyOrder("SKIN");
        // A high temperature is a fever even when nobody wrote it.
        assertThat(CaseSimilarity.families("Đi khập khiễng", new BigDecimal("39.8"))).containsExactlyInAnyOrder("LAME", "FEVER");
        assertThat(CaseSimilarity.families("Chảy dãi, loét miệng nhẹ.", null)).containsExactlyInAnyOrder("MOUTH");
    }

    @Test
    void scoresSharedSymptomsTheSeasonAndTheBarn() {
        var now = CaseSimilarity.Features.of(UUID.randomUUID(), LocalDateTime.of(2026, 10, 3, 8, 0), BARN_A, "FATTENING",
                "Sốt, ho, chảy nước mũi", new BigDecimal("40.1"));
        var lastYear = CaseSimilarity.Features.of(UUID.randomUUID(), LocalDateTime.of(2025, 9, 25, 8, 0), BARN_A, "FATTENING",
                "Sốt cao, thở nhanh, bỏ ăn", new BigDecimal("40.4"));

        var match = CaseSimilarity.match(now, lastYear).orElseThrow();
        // Families: fever 0.6 + respiratory 1.5 shared of 0.6 + 1.5 + appetite 0.5 → 0.81 × 0.6 = 0.48;
        // 8 days apart in the year +0.25; same barn +0.1 (the same barn type is not counted again).
        assertThat(match.percent()).isEqualTo(83);
        assertThat(match.reasons()).containsExactly("Cùng triệu chứng: sốt, hô hấp", "Cùng kỳ năm 2025", "Cùng chuồng");
    }

    @Test
    void nothingInCommonIsNoMatch() {
        var skin = CaseSimilarity.Features.of(UUID.randomUUID(), LocalDateTime.of(2026, 10, 3, 8, 0), BARN_A, "FATTENING",
                "Nổi cục trên da", null);
        var cough = CaseSimilarity.Features.of(UUID.randomUUID(), LocalDateTime.of(2026, 10, 1, 8, 0), BARN_A, "FATTENING",
                "Ho khan", null);
        assertThat(CaseSimilarity.match(skin, cough)).isEmpty();
        // A fever alone is too common to make two cases alike.
        var feverDiarrhoea = CaseSimilarity.Features.of(UUID.randomUUID(), LocalDateTime.of(2026, 10, 2, 8, 0), BARN_A, "FATTENING",
                "Tiêu chảy nhẹ", new BigDecimal("39.6"));
        var feverCough = CaseSimilarity.Features.of(UUID.randomUUID(), LocalDateTime.of(2026, 10, 3, 8, 0), BARN_A, "FATTENING",
                "Ho, thở nhanh", new BigDecimal("40.1"));
        assertThat(CaseSimilarity.match(feverCough, feverDiarrhoea)).isEmpty();
        // Another barn of the same kind, a week apart the same year.
        var skinB = CaseSimilarity.Features.of(UUID.randomUUID(), LocalDateTime.of(2026, 9, 26, 8, 0), BARN_B, "FATTENING",
                "Viêm da nổi cục, sốt", new BigDecimal("40.2"));
        var m = CaseSimilarity.match(skin, skinB).orElseThrow();
        assertThat(m.reasons()).containsExactly("Cùng triệu chứng: nốt da", "Cùng đợt, cách 7 ngày", "Cùng loại chuồng");
        // Five weeks earlier the same year is not the same outbreak.
        var skinEarlier = CaseSimilarity.Features.of(UUID.randomUUID(), LocalDateTime.of(2026, 8, 28, 8, 0), BARN_B, "FATTENING",
                "Nốt sần trên da", null);
        assertThat(CaseSimilarity.match(skin, skinEarlier).orElseThrow().reasons()).contains("Trước đó 36 ngày");
    }
}
