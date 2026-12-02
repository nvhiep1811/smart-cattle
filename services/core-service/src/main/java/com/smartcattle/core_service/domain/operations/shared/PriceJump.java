package com.smartcattle.core_service.domain.operations.shared;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.math.BigDecimal;

/**
 * A reference price far from the one it is compared with (more than 3× or less than ⅓) is most likely a typo — a digit
 * too many or too few — and is refused unless the owner confirms it ({@code PRICE_JUMP_UNCONFIRMED}).
 */
public final class PriceJump {
    private static final BigDecimal FACTOR = BigDecimal.valueOf(3);

    private PriceJump() { }

    /** True when {@code price} is more than 3× or less than ⅓ of a positive {@code basis}. */
    public static boolean beyond(BigDecimal basis, BigDecimal price) {
        if (basis == null || price == null || basis.signum() <= 0) return false;
        return price.compareTo(basis.multiply(FACTOR)) > 0 || price.multiply(FACTOR).compareTo(basis) < 0;
    }

    public static AppException unconfirmed(BigDecimal basis, BigDecimal price, String comparedWith) {
        return new AppException(ErrorCode.PRICE_JUMP_UNCONFIRMED,
                "New reference price differs by more than 3x from the " + comparedWith + " ("
                        + plain(basis) + " -> " + plain(price) + ")");
    }

    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }
}
