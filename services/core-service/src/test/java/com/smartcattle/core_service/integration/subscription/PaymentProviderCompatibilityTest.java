package com.smartcattle.core_service.integration.subscription;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.CreateLink;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.PaymentLink;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.Observation;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.ObservedTransfer;
import com.smartcattle.core_service.integration.payment.PayOsClient;
import com.smartcattle.core_service.integration.payment.PayOsQueryClient;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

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

    @Test void signedTransferFactsRemainInMemoryWithoutChangingTheLegacyStoredObservation() throws Exception {
        var fact = new ObservedTransfer(
                10000,"bank-ref","2026-11-14T03:00:00Z");
        var domain = new Observation(123,10000,"link","PAID",10000,0,"bank-ref",List.of(fact));
        var transport = new PayOsQueryClient.Observation(123,10000,"link","PAID",10000,0,"bank-ref",
                List.of(new PayOsQueryClient.Transfer(10000,"bank-ref","2026-11-14T03:00:00Z")));
        assertThat(domain.transfers()).containsExactly(fact);
        assertThat(transport.transfers()).hasSize(1);
        var jackson3 = JsonMapper.builder().build();
        var expected = new LegacyObservation(123,10000,"link","PAID",10000,0,"bank-ref");
        for (Object value : List.of(domain,transport)) {
            for (String encoded : List.of(json.writeValueAsString(value),jackson3.writeValueAsString(value))) {
                // A strict reader with the actual seven-field legacy shape must still accept every write.
                assertThat(json.readTree(encoded).has("transfers")).isFalse();
                assertThat(json.readValue(encoded,LegacyObservation.class)).isEqualTo(expected);
                assertThat(json.readValue(encoded,Observation.class).transfers()).isEmpty();
            }
        }
    }

    private record LegacyObservation(long orderCode,long amount,String paymentLinkId,String status,
            long amountPaid,long amountRemaining,String reference) { }
}
