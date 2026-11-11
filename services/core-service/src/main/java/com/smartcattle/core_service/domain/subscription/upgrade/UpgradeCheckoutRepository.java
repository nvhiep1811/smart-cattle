package com.smartcattle.core_service.domain.subscription.upgrade;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Binding persistence only; checkout creation never converts service coverage or posts credit. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class UpgradeCheckoutRepository {
    private final JdbcTemplate jdbc;

    Optional<UUID> orderId(UUID farm, UUID quote) {
        return jdbc.query("SELECT checkout_order_id FROM subscription_upgrade_quotes WHERE farm_id=? AND id=? AND checkout_order_id IS NOT NULL",
                (row,n) -> row.getObject(1,UUID.class),farm,quote).stream().findFirst();
    }

    void bind(UUID farm, UUID quote, UUID order, long payable) {
        if (jdbc.update("UPDATE subscription_orders SET upgrade_quote_id=?,payable_vnd=? WHERE farm_id=? AND id=? AND operation='UPGRADE' AND status='PREPARED' AND upgrade_quote_id IS NULL",
                quote,payable,farm,order)!=1
                || jdbc.update("UPDATE subscription_upgrade_quotes SET checkout_order_id=?,status='CHECKOUT' WHERE farm_id=? AND id=? AND status='PREPARED' AND checkout_order_id IS NULL",
                order,farm,quote)!=1) throw new AppException(ErrorCode.CONFLICT,"Upgrade checkout binding changed");
    }
}
