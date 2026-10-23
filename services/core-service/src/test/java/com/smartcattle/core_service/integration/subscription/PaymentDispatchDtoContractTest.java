package com.smartcattle.core_service.integration.subscription;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.subscription.dto.PaymentDispatchDtos;
import com.smartcattle.core_service.domain.subscription.dto.PaymentDispatchDtos.Ticket;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class PaymentDispatchDtoContractTest {
    @Test void sharedTicketKeepsItsStoredShapeWithoutDependingOnService() throws Exception {
        var json = new ObjectMapper();
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000001");
        var ticket = new Ticket(id, id, id, "test", false, "PREPARED", null, null, null);
        String stored = """
                {"farmId":"00000000-0000-0000-0000-000000000001",
                 "orderId":"00000000-0000-0000-0000-000000000001",
                 "token":"00000000-0000-0000-0000-000000000001",
                 "channel":"test","send":false,"status":"PREPARED",
                 "request":null,"link":null,"observation":null}
                """;
        assertThat(json.readTree(json.writeValueAsString(ticket))).isEqualTo(json.readTree(stored));
        assertThat(json.readValue(stored, Ticket.class)).isEqualTo(ticket);
        assertThat(Ticket.class.getEnclosingClass()).isEqualTo(PaymentDispatchDtos.class);
    }
}
