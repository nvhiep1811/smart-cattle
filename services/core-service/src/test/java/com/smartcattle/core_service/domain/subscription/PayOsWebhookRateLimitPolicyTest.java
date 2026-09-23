package com.smartcattle.core_service.domain.subscription;

import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.domain.subscription.controller.PayOsWebhookController;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.assertj.core.api.Assertions.assertThat;

class PayOsWebhookRateLimitPolicyTest {

    @Test
    void webhookEndpointHasASeparateConservativeRateLimit() throws NoSuchMethodException {
        Method receive = PayOsWebhookController.class.getDeclaredMethod("receive", JsonNode.class);
        RateLimit policy = receive.getAnnotation(RateLimit.class);

        assertThat(policy).isNotNull();
        assertThat(policy.limit()).isEqualTo(120);
        assertThat(policy.durationSeconds()).isEqualTo(60);
        assertThat(policy.keyPrefix()).isEqualTo("rate_limit:payos-webhook:");
    }
}
