package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest.Operation;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PaymentDispatchDescriptionTest {

    @Test
    void formatsCleanAsciiDescriptionsWithin25CharsWithoutWordTruncation() {
        assertThat(PaymentDispatchService.formatDescription(Operation.PURCHASE, "Pro", 9))
                .isEqualTo("SmartCattle Goi Pro 9")
                .matches("[A-Za-z0-9 ]{1,25}");

        assertThat(PaymentDispatchService.formatDescription(Operation.PURCHASE, "Trang trại Đặc biệt Cao cấp", 12))
                .isEqualTo("SmartCattle Goi 12")
                .matches("[A-Za-z0-9 ]{1,25}");

        assertThat(PaymentDispatchService.formatDescription(Operation.RENEW, "Pro", 10))
                .isEqualTo("SmartCattle Gia han 10")
                .matches("[A-Za-z0-9 ]{1,25}");

        assertThat(PaymentDispatchService.formatDescription(Operation.CHANGE, "Pro", 11))
                .isEqualTo("SmartCattle Doi goi 11")
                .matches("[A-Za-z0-9 ]{1,25}");

        assertThat(PaymentDispatchService.formatDescription(Operation.UPGRADE, "Pro", 12))
                .isEqualTo("SmartCattle Nang cap 12")
                .matches("[A-Za-z0-9 ]{1,25}");

        assertThat(PaymentDispatchService.formatDescription(Operation.UPGRADE, "Pro", 9007199254740991L))
                .isEqualTo("SmartCattle")
                .matches("[A-Za-z0-9 ]{1,25}");
    }
}
