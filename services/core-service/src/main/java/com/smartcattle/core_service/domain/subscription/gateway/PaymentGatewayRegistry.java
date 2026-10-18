package com.smartcattle.core_service.domain.subscription.gateway;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/** Exact configured merchant IDs only. Never reroute an outstanding intent to a different merchant. */
public final class PaymentGatewayRegistry {
    private final Map<String, PaymentGateway> gateways;
    private final String checkoutChannel;

    public PaymentGatewayRegistry(Collection<PaymentGateway> registered, String checkoutChannel) {
        if (!valid(checkoutChannel) || registered == null) throw new IllegalArgumentException("Invalid payment registry");
        var map = new HashMap<String, PaymentGateway>();
        for (PaymentGateway gateway : registered) {
            if (gateway == null || !valid(gateway.channel()) || map.putIfAbsent(gateway.channel(), gateway) != null) {
                throw new IllegalArgumentException("Invalid or duplicate payment merchant channel");
            }
        }
        this.gateways = Map.copyOf(map);
        this.checkoutChannel = checkoutChannel;
    }

    public PaymentGateway checkout() { return require(checkoutChannel); }

    public PaymentGateway require(String channel) {
        PaymentGateway gateway = channel == null ? null : gateways.get(channel);
        if (gateway == null) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Payment merchant channel is unavailable");
        return gateway;
    }

    private boolean valid(String channel) { return channel != null && channel.matches("[A-Za-z0-9._:-]{1,128}"); }
}
