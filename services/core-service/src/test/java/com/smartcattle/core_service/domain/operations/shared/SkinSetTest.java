package com.smartcattle.core_service.domain.operations.shared;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SkinSetTest {
    private static void refused(Runnable call, ErrorCode code) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }

    @Test void aSideIsOneOfTheFourAroundTheCow() {
        assertThat(SkinSet.side(" left ")).isEqualTo("LEFT");
        refused(() -> SkinSet.side("TOP"), ErrorCode.INVALID_INPUT);
        refused(() -> SkinSet.side(null), ErrorCode.INVALID_INPUT);
    }

    @Test void aPinLiesOnThePhotoOfItsSide() {
        var pin = SkinSet.pin("front", new BigDecimal("0.4216"), BigDecimal.ONE);
        assertThat(pin.side()).isEqualTo("FRONT");
        assertThat(pin.x()).isEqualByComparingTo("0.422");
        refused(() -> SkinSet.pin("FRONT", null, BigDecimal.ONE), ErrorCode.INVALID_INPUT);
        refused(() -> SkinSet.pin("FRONT", new BigDecimal("1.01"), BigDecimal.ZERO), ErrorCode.INVALID_INPUT);
        refused(() -> SkinSet.pin("FRONT", BigDecimal.ZERO, new BigDecimal("-0.1")), ErrorCode.INVALID_INPUT);
    }

    @Test void eachSideIsPhotographedOnce() {
        SkinSet.roomForSide("LEFT", List.of("FRONT"));
        refused(() -> SkinSet.roomForSide("LEFT", List.of("LEFT")), ErrorCode.CONFLICT);
    }

    @Test void twoCloseUpsAtMost() {
        SkinSet.roomForCloseUp(1);
        refused(() -> SkinSet.roomForCloseUp(2), ErrorCode.CONFLICT);
    }

    @Test void onlyACloseUpTheAiSuspectsIsPlacedAndOnAPhotographedSide() {
        var pin = SkinSet.pin("LEFT", new BigDecimal("0.4"), new BigDecimal("0.5"));
        SkinSet.place("LSD", pin, List.of("LEFT"));
        refused(() -> SkinSet.place("HEALTHY", pin, List.of("LEFT")), ErrorCode.CONFLICT);
        refused(() -> SkinSet.place("LSD", pin, List.of("FRONT")), ErrorCode.INVALID_INPUT);
    }

    @Test void aSidePhotoHoldingACloseUpStays() {
        SkinSet.canTakeOffSide("REAR", List.of("LEFT"));
        refused(() -> SkinSet.canTakeOffSide("LEFT", List.of("LEFT")), ErrorCode.CONFLICT);
    }

    @Test void aSetIsWholeWithFourSidesTwoCloseUpsAndEverySuspectPlaced() {
        var all = List.of("LEFT", "FRONT", "RIGHT", "REAR");
        var placed = SkinSet.pin("LEFT", BigDecimal.ONE, BigDecimal.ONE);
        var healthy = new SkinSet.CloseUp("HEALTHY", null);
        var suspect = new SkinSet.CloseUp("LSD", placed);
        assertThat(SkinSet.complete(all, List.of(healthy, healthy))).isTrue();
        assertThat(SkinSet.complete(all, List.of(healthy, suspect))).isTrue();
        assertThat(SkinSet.complete(all, List.of(healthy))).isFalse();
        assertThat(SkinSet.complete(all, List.of(healthy, new SkinSet.CloseUp("LSD", null)))).isFalse();
        assertThat(SkinSet.complete(all, List.of(healthy, new SkinSet.CloseUp("HEALTHY", placed)))).isFalse();
        assertThat(SkinSet.complete(List.of("FRONT", "RIGHT", "REAR"), List.of(healthy, healthy))).isFalse();
        assertThat(SkinSet.complete(List.of("FRONT", "RIGHT", "REAR", "REAR"), List.of(healthy, healthy))).isFalse();
        assertThat(SkinSet.PHOTOS).isEqualTo(6);
    }
}
