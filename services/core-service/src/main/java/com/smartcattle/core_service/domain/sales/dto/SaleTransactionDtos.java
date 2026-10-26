package com.smartcattle.core_service.domain.sales.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.List;
import java.util.UUID;

public final class SaleTransactionDtos {
    private SaleTransactionDtos() {}
    public record LineRequest(@NotNull UUID cattleId,
            @NotNull @Positive @Digits(integer=9,fraction=3) BigDecimal actualWeightKg,
            @NotNull @Positive @Digits(integer=15,fraction=2) BigDecimal pricePerKg,
            UUID salePlanItemId,@Size(max=2000) String note) {
        @JsonAnySetter public void rejectUnknown(String field,Object value) {unknown(field);}
    }
    public record PreviewRequest(@NotNull LocalDateTime soldAt,@Size(max=2000) String buyerInfo,
            @Size(max=150) String documentCode,@Size(max=2000) String note,
            @NotNull @Size(min=1,max=200) List<@NotNull @Valid LineRequest> items) {
        @JsonAnySetter public void rejectUnknown(String field,Object value) {unknown(field);}
    }
    public record ConfirmRequest(@NotNull UUID previewId) {
        @JsonAnySetter public void rejectUnknown(String field,Object value) {unknown(field);}
    }
    private static void unknown(String field) {throw new IllegalArgumentException("Unknown sale transaction field: "+field);}
    public record Line(UUID cattleId,String cattleCode,BigDecimal actualWeightKg,BigDecimal pricePerKg,
            BigDecimal amount,UUID salePlanItemId,Long planVersion,String note) {}
    public record Preview(UUID id,Instant expiresAt,LocalDateTime soldAt,String buyerInfo,String documentCode,
            String note,int cattleCount,BigDecimal totalWeightKg,BigDecimal totalAmount,List<Line> items) {}
    public record Sale(UUID id,UUID farmId,LocalDateTime soldAt,String buyerInfo,String documentCode,String note,
            int cattleCount,BigDecimal totalWeightKg,BigDecimal totalAmount,UUID confirmedBy,Instant createdAt,List<Line> items) {}
}
