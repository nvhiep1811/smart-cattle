package com.smartcattle.core_service.domain.operations.acceptance;

import java.time.LocalDate;
import java.util.List;

/**
 * How a lot's ration follows its trough (design: điều chỉnh khẩu phần theo sức ăn, 2026-11-15): the worker says at each
 * meal whether the trough still had feed (Còn) or was eaten up (Hết). Three days running of every meal eaten up add a bag
 * to each meal; three days running of leftovers take one off. Only days since the last change count.
 */
final class Appetite {
    private Appetite() {}

    /** Days of three in a row that decide a change. */
    static final int DAYS = 3;

    /** One day's meals: whether any had leftovers, whether any was eaten up. */
    record Day(LocalDate date, boolean anyLeft, boolean anyEmpty) {
        boolean allEmpty() { return anyEmpty && !anyLeft; }
        boolean allLeft() { return anyLeft && !anyEmpty; }
    }

    /** +1, −1 or 0 bags a meal, from the days since the last change, oldest first. */
    static int change(List<Day> days) {
        if (days.size() < DAYS) return 0;
        var last = days.subList(days.size() - DAYS, days.size());
        if (last.stream().allMatch(Day::allEmpty)) return 1;
        if (last.stream().allMatch(Day::allLeft)) return -1;
        return 0;
    }

    /**
     * The extra bags learned for {@code learnedHeads} cows, for the {@code heads} the lot has now, to the half bag
     * (10 cows +2 bags, 5 left: +1). Rows from before heads were kept are taken as they are.
     */
    static java.math.BigDecimal scaled(java.math.BigDecimal bags, Integer learnedHeads, int heads) {
        if (bags == null) return java.math.BigDecimal.ZERO;
        if (learnedHeads == null || learnedHeads <= 0) return bags;
        return bags.multiply(java.math.BigDecimal.valueOf(heads * 2L))
                .divide(java.math.BigDecimal.valueOf(learnedHeads), 0, java.math.RoundingMode.HALF_UP)
                .divide(java.math.BigDecimal.valueOf(2), 1, java.math.RoundingMode.UNNECESSARY);
    }
}
