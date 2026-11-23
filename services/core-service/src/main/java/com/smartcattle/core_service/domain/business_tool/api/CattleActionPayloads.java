package com.smartcattle.core_service.domain.business_tool.api;

import com.smartcattle.core_service.domain.business_tool.api.BusinessActionCommand;

import com.smartcattle.core_service.domain.cattle.dto.CattleDtos;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** User-supplied observations remain separate from the immutable server execution basis. */
public final class CattleActionPayloads {
    private CattleActionPayloads() { }

    public record Growth(@NotNull UUID cattleId, @NotNull LocalDateTime measuredAt,
            @NotNull @DecimalMin(value="0", inclusive=false) @Digits(integer=9, fraction=3) BigDecimal weightKg,
            @Size(max=1000) String note) {
        public CattleDtos.GrowthRequest request() { return new CattleDtos.GrowthRequest(measuredAt, weightKg, note); }
    }
    public record Movement(@NotNull UUID cattleId, @NotNull UUID toBarnId, @NotNull LocalDateTime movedAt,
            @NotBlank @Size(max=1000) String reason) {
        public CattleDtos.MovementRequest request() { return new CattleDtos.MovementRequest(toBarnId, movedAt, reason); }
    }
    public record Basis(int schemaVersion, UUID cattleId, String cattleCode, String status,
            LocalDate entryDate, UUID fromBarnId, Long movementCount) { }

    public static boolean supports(String tool) {
        return "growth_record.create".equals(tool) || "cattle_movement.create".equals(tool);
    }

    public static Map<String, Object> preview(BusinessActionCommand command, Basis basis) {
        if (basis == null || basis.schemaVersion() != 1) throw new IllegalArgumentException("Cattle proposal basis is required");
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("cattleId", basis.cattleId()); result.put("cattleCode", basis.cattleCode());
        if (command instanceof BusinessActionCommand.GrowthRecord growth) {
            result.put("measuredAt", growth.payload().measuredAt());
            result.put("weightKg", growth.payload().weightKg()); result.put("note", growth.payload().note());
        } else if (command instanceof BusinessActionCommand.CattleMovement movement) {
            result.put("fromBarnId", basis.fromBarnId()); result.put("toBarnId", movement.payload().toBarnId());
            result.put("movedAt", movement.payload().movedAt()); result.put("reason", movement.payload().reason());
        } else throw new IllegalArgumentException("Unsupported cattle proposal");
        return result;
    }
}
