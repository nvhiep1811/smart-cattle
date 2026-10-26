package com.smartcattle.core_service.domain.reporting.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

public final class ScopedFinancialDtos {
    private ScopedFinancialDtos() {}
    public enum Scope { CATTLE, PRODUCTION_BATCH }
    public record Unresolved(String reason,long recordCount,BigDecimal amount) {}
    public record FarmContext(BigDecimal barnExpenses,BigDecimal farmGeneralExpenses,
            List<Unresolved> unresolvedCattleExpenses,List<Unresolved> unresolvedSales) {}
    public record Report(Scope scope,UUID scopeId,UUID farmId,LocalDate from,LocalDate to,String currency,
            BigDecimal revenue,BigDecimal directExpenses,BigDecimal attributedCattleExpenses,
            BigDecimal identifiedExpenses,BigDecimal periodDifference,FarmContext farmContext,
            String interpretation,String allocationPolicy) {}
}
