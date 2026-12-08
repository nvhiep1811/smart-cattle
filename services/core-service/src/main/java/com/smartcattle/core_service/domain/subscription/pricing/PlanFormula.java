package com.smartcattle.core_service.domain.subscription.pricing;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.math.BigDecimal;
import java.math.RoundingMode;

public record PlanFormula(
        long baseFeeVnd, long perCowVnd, int freeCows,
        int staffBase, int staffPerStep, int farms,
        boolean scanOn, double scanBase, double scanPerCow,
        boolean botOn, double botBase, double botPerCow,
        boolean fcrReport, boolean lotProfit, int stepCows) {

    private static final int STAFF_STEP_COWS = 50;

    public PlanQuote quote(int cows) {
        if (stepCows < 1) {
            throw new AppException(ErrorCode.INVALID_INPUT, "formula.stepCows: Must be at least 1");
        }
        long paidCows = Math.max(0L, (long) cows - freeCows);
        if (cows < 1 || paidCows % stepCows != 0) {
            throw new AppException(ErrorCode.INVALID_INPUT, "cows: Must be positive and match the plan's purchase step");
        }
        long priceVnd = BigDecimal.valueOf(perCowVnd).multiply(BigDecimal.valueOf(paidCows))
                .add(BigDecimal.valueOf(baseFeeVnd)).longValueExact();
        int staffSeats = Math.addExact(staffBase, Math.multiplyExact(staffPerStep, cows / STAFF_STEP_COWS));
        Long aiVisionMonthly = scanOn ? allowance(scanBase, scanPerCow, cows) : null;
        Long aiAgentMonthly = botOn ? allowance(botBase, botPerCow, cows) : null;
        return new PlanQuote(cows, priceVnd, staffSeats, farms, aiVisionMonthly, aiAgentMonthly, fcrReport, lotProfit);
    }

    private static long allowance(double base, double perCow, int cows) {
        return BigDecimal.valueOf(perCow).multiply(BigDecimal.valueOf(cows))
                .add(BigDecimal.valueOf(base)).setScale(0, RoundingMode.HALF_UP).longValueExact();
    }
}
