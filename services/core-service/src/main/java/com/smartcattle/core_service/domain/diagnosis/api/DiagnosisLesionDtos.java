package com.smartcattle.core_service.domain.diagnosis.api;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Where on the animal a saved skin scan was taken, marked on the cow's side view in the field app. */
public final class DiagnosisLesionDtos {
    private DiagnosisLesionDtos() { }

    public enum Side { LEFT, RIGHT }

    public enum Region { HEAD, NECK, SHOULDER, BACK, FLANK, BELLY, RUMP, LEG, TAIL }

    /** {@code x}, {@code y}: 0..1 on the side-view picture, from its top-left corner, head to the right. */
    public record LocationRequest(@NotNull Side side, @NotNull Region region,
                                  @NotNull @DecimalMin("0") @DecimalMax("1") BigDecimal x,
                                  @NotNull @DecimalMin("0") @DecimalMax("1") BigDecimal y) { }

    public record Location(Side side, Region region, BigDecimal x, BigDecimal y) { }

    public record LocatedScan(UUID id, Location location, Instant locatedAt) { }
}
