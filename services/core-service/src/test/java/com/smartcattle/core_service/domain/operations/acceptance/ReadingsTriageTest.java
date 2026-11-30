package com.smartcattle.core_service.domain.operations.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.smartcattle.core_service.domain.operations.acceptance.ReadingsTriage.Scan;
import com.smartcattle.core_service.domain.operations.healthcase.HealthSigns;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

/** T-A1 … T-A9 of the urgent readings design: one strong signal, or two weak ones, make readings urgent. */
class ReadingsTriageTest {
    private final ReadingsTriage triage = new ReadingsTriage(new BigDecimal("39.5"),
            new BigDecimal("80"), new BigDecimal("10"));

    private ReadingsTriage.Result of(String temp, String kg, String before, List<String> signs, int typed, List<Scan> scans) {
        return triage.triage(temp == null ? null : new BigDecimal(temp), kg == null ? null : new BigDecimal(kg),
                before == null ? null : new BigDecimal(before), signs, typed, scans,
                code -> HealthSigns.SIGNS.stream().filter(s -> s.code().equals(code)).findFirst().orElse(null));
    }

    private static List<String> keys(ReadingsTriage.Result r) {
        return r.signals().stream().map(s -> s.key() + ":" + s.strength()).toList();
    }

    @Test void aHealthyTemperatureIsNotUrgent() {
        var r = of("38.6", null, null, List.of(), 0, List.of());
        assertThat(r.urgent()).isFalse();
        assertThat(r.signals()).isEmpty();
    }

    @Test void aFeverAloneIsUrgent() {
        var r = of("39.5", null, null, List.of(), 0, List.of());
        assertThat(r.urgent()).isTrue();
        assertThat(keys(r)).containsExactly("FEVER:STRONG");
    }

    @Test void normalUpperBoundRaisesNoTemperatureSignal() {
        var r = of("39.3", null, null, List.of(), 0, List.of());
        assertThat(r.urgent()).isFalse();
        assertThat(r.signals()).isEmpty();
    }

    @Test void twoWeakSignalsAreUrgent() {
        var r = of("39.3", null, null, List.of("DULL", "EAT_LESS"), 0, List.of());
        assertThat(r.urgent()).isTrue();
        assertThat(keys(r)).containsExactly("SIGN:WEAK", "SIGN:WEAK");
    }

    @Test void aWeightDropAloneIsNotUrgentButWithASignItIs() {
        assertThat(of(null, "250", "262", List.of(), 0, List.of()).urgent()).isFalse();
        assertThat(keys(of(null, "250", "262", List.of(), 0, List.of()))).containsExactly("WEIGHT_DROP:WEAK");
        assertThat(of(null, "250", "262", List.of("DULL"), 0, List.of()).urgent()).isTrue();
    }

    @Test void theSurestLsdPhotoOfThePileMakesItUrgent() {
        var r = of(null, null, null, List.of(), 0,
                List.of(new Scan("HEALTHY", new BigDecimal("91")), new Scan("LSD", new BigDecimal("87.4")), new Scan("HEALTHY", new BigDecimal("70"))));
        assertThat(r.urgent()).isTrue();
        assertThat(r.signals()).singleElement().satisfies(s -> {
            assertThat(s.key()).isEqualTo("AI");
            assertThat(s.strength()).isEqualTo("STRONG");
            assertThat(s.value()).isEqualTo("87");
        });
    }

    @Test void anUnsureLsdPhotoIsOnlyWeak() {
        var r = of(null, null, null, List.of(), 0, List.of(new Scan("LSD", new BigDecimal("62"))));
        assertThat(r.urgent()).isFalse();
        assertThat(keys(r)).containsExactly("AI:WEAK");
    }

    @Test void aSeriousSignAloneIsUrgentAndTypedSignsCountOnce() {
        assertThat(keys(of(null, null, null, List.of("SKIN_NODULES"), 0, List.of()))).containsExactly("SIGN:STRONG");
        assertThat(keys(of(null, null, null, List.of("NOT_EATING"), 0, List.of()))).containsExactly("SIGN:STRONG");
        var typed = of(null, null, null, List.of(), 3, List.of());
        assertThat(typed.urgent()).isFalse();
        assertThat(keys(typed)).containsExactly("OTHER_SIGN:WEAK");
    }

    @Test void theEdgesFallAsAgreed() {
        assertThat(keys(of("39.4", null, null, List.of(), 0, List.of()))).isEmpty();
        assertThat(keys(of("39.5", null, null, List.of(), 0, List.of()))).containsExactly("FEVER:STRONG");
        assertThat(keys(of("40.0", null, null, List.of(), 0, List.of()))).containsExactly("FEVER:STRONG");
        // A drop of exactly the threshold is not past it.
        assertThat(keys(of(null, "252", "262", List.of(), 0, List.of()))).isEmpty();
        assertThat(keys(of(null, "251.9", "262", List.of(), 0, List.of()))).containsExactly("WEIGHT_DROP:WEAK");
        assertThat(keys(of(null, null, null, List.of(), 0, List.of(new Scan("LSD", new BigDecimal("80")))))).containsExactly("AI:STRONG");
    }
}
