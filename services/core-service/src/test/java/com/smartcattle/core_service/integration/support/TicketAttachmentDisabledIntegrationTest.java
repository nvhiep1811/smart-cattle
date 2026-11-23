package com.smartcattle.core_service.integration.support;

import com.smartcattle.core_service.testsupport.attachment.TicketAttachmentFixture;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties={"app.attachments.enabled=false","app.attachments.storage-max-bytes=0","app.attachments.farm-storage-max-bytes=0"})
class TicketAttachmentDisabledIntegrationTest extends TicketAttachmentFixture {
    @Test void textTicketReplyAndReadsWorkWhileAttachmentsDisabled() throws Exception {
        UUID ticket=ticket();
        assertThat(reply(actor,ticket,"text","Help",List.of()).getResponse().getStatus()).isEqualTo(201);
        assertThat(reply(admin,ticket,"admin","Reply",List.of()).getResponse().getStatus()).isEqualTo(201);
        assertThat(ticketRead(actor,ticket,true).size()).isEqualTo(2);
        assertThat(ticketRead(admin,ticket,false).path("attachments").size()).isZero();
        assertThat(reply(actor,ticket,"file","Text",List.of(UUID.randomUUID())).getResponse().getStatus()).isEqualTo(503);
        assertThat(ticketRead(actor,ticket,true).size()).isEqualTo(2);
    }
}
