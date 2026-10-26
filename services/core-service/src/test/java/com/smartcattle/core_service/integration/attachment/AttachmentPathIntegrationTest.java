package com.smartcattle.core_service.integration.attachment;

import com.smartcattle.core_service.testsupport.attachment.TicketAttachmentFixture;

import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

/** Paths come from the trusted access channel on create, replay and batch read. */
class AttachmentPathIntegrationTest extends TicketAttachmentFixture {
    @Test void ticketOpeningAndRepliesHydratePathsForTheirCurrentReader() throws Exception {
        UUID draft=draft(Purpose.SUPPORT_TICKET_CREATE),id=ready(Purpose.SUPPORT_TICKET_CREATE,null,draft);
        var created=createTicket("create","Help",draft,List.of(id));
        UUID ticket=UUID.fromString(data(created).path("id").asString());
        String tenant="/api/v1/attachments/"+id+"/content",administrator="/api/v1/admin/attachments/"+id+"/content";
        assertThat(data(created).path("attachments").get(0).path("downloadPath").asString()).isEqualTo(tenant);
        assertThat(data(createTicket("create","Help",draft,List.of(id))).path("attachments").get(0).path("downloadPath").asString()).isEqualTo(tenant);
        assertThat(ticketRead(actor,ticket,false).path("attachments").get(0).path("downloadPath").asString()).isEqualTo(tenant);
        assertThat(ticketRead(admin,ticket,false).path("attachments").get(0).path("downloadPath").asString()).isEqualTo(administrator);
        assertThat(ticketRead(admin,ticket,true).get(0).path("attachments").get(0).path("downloadPath").asString()).isEqualTo(administrator);
        UUID replyFile=ready(admin,Purpose.SUPPORT_TICKET_MESSAGE,ticket,null);
        var first=reply(admin,ticket,"reply",null,List.of(replyFile));
        assertThat(first.getResponse().getStatus()).isEqualTo(201);
        assertThat(data(first).path("attachments").get(0).path("downloadPath").asString()).isEqualTo("/api/v1/admin/attachments/"+replyFile+"/content");
        assertThat(data(reply(admin,ticket,"reply",null,List.of(replyFile)))).isEqualTo(data(first));
        assertThat(ticketRead(actor,ticket,true).get(1).path("attachments").get(0).path("downloadPath").asString()).isEqualTo("/api/v1/attachments/"+replyFile+"/content");
    }

    @Test void conversationOpeningAndAdminReplyUseReaderSpecificPathsOnReplay() throws Exception {
        UUID draft=draft(Purpose.SUPPORT_CONVERSATION_CREATE),id=ready(Purpose.SUPPORT_CONVERSATION_CREATE,null,draft);
        var created=create("conversation","Help",draft,List.of(id));
        UUID conversation=UUID.fromString(data(created).path("id").asString());
        assertThat(messages(actor,conversation).get(0).path("attachments").get(0).path("downloadPath").asString()).isEqualTo("/api/v1/attachments/"+id+"/content");
        assertThat(messages(admin,conversation).get(0).path("attachments").get(0).path("downloadPath").asString()).isEqualTo("/api/v1/admin/attachments/"+id+"/content");
        UUID replyFile=ready(admin,Purpose.SUPPORT_CONVERSATION_MESSAGE,conversation,null);
        var first=send(admin,conversation,"reply",null,List.of(replyFile));
        assertThat(first.getResponse().getStatus()).isEqualTo(201);
        assertThat(data(first).path("attachments").get(0).path("downloadPath").asString()).isEqualTo("/api/v1/admin/attachments/"+replyFile+"/content");
        assertThat(data(send(admin,conversation,"reply",null,List.of(replyFile)))).isEqualTo(data(first));
        assertThat(messages(actor,conversation).get(1).path("attachments").get(0).path("downloadPath").asString()).isEqualTo("/api/v1/attachments/"+replyFile+"/content");
    }
}
