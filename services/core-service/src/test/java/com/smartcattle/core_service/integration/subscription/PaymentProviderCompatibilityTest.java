package com.smartcattle.core_service.integration.subscription;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.CreateLink;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.PaymentLink;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.Observation;
import com.smartcattle.core_service.integration.payment.PayOsClient;
import com.smartcattle.core_service.integration.payment.PayOsQueryClient;
import java.time.Instant;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PaymentProviderCompatibilityTest {
    private final ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule());

    @Test void existingRequestLinkAndObservationRemainReadableByBothBinaries() throws Exception {
        String request = """
                {"orderCode":9007199254740991,"amount":10000,"description":"SMARTCATT",
                 "cancelUrl":"https://app.example/cancel","returnUrl":"https://app.example/return",
                 "expiresAt":"2026-10-18T12:00:00Z"}
                """;
        String link = """
                {"orderCode":9007199254740991,"amount":10000,"paymentLinkId":"existing-link",
                 "checkoutUrl":"https://pay.payos.vn/web/existing-link","qrCode":"literal-qr"}
                """;
        String observation = """
                {"orderCode":9007199254740991,"amount":10000,"paymentLinkId":"existing-link",
                 "status":"PAID","amountPaid":10000,"amountRemaining":0,"reference":"bank-ref"}
                """;
        CreateLink decoded = json.readValue(request, CreateLink.class);
        assertThat(decoded.orderCode()).isEqualTo(9007199254740991L);
        assertThat(decoded.expiresAt()).isEqualTo(Instant.parse("2026-10-18T12:00:00Z"));
        assertThat(json.readValue(json.writeValueAsString(decoded), PayOsClient.CreateLink.class))
                .isEqualTo(json.readValue(request, PayOsClient.CreateLink.class));
        assertThat(json.readValue(json.writeValueAsString(json.readValue(link, PaymentLink.class)), PayOsClient.PaymentLink.class))
                .isEqualTo(json.readValue(link, PayOsClient.PaymentLink.class));
        assertThat(json.readValue(json.writeValueAsString(json.readValue(observation, Observation.class)), PayOsQueryClient.Observation.class))
                .isEqualTo(json.readValue(observation, PayOsQueryClient.Observation.class));
        assertThat(json.readTree(json.writeValueAsString(json.readValue(observation, Observation.class))))
                .isEqualTo(json.readTree(observation));
        assertThat(json.readValue(observation.replace(",\"reference\":\"bank-ref\"", ""), Observation.class).reference()).isNull();
    }
}
