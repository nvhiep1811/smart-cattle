package com.smartcattle.core_service.integration.communication;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class FarmChatAttachmentPathIntegrationTest extends FarmChatAttachmentFixture {
    @Test void sendReplayAndParticipantPageExposeOnlyTenantDownloadPath() throws Exception {
        UUID id=ready();
        var first=send("file",null,List.of(id));
        assertThat(first.getResponse().getStatus()).isEqualTo(201);
        assertThat(data(first).path("attachments").get(0).path("downloadPath").asString()).isEqualTo("/api/v1/attachments/"+id+"/content");
        assertThat(data(send("file",null,List.of(id)))).isEqualTo(data(first));
        var page=asActor(()->chat.messages(farm,conversation,0,20));
        assertThat(page.items().get(0).attachments().get(0).downloadPath()).isEqualTo("/api/v1/attachments/"+id+"/content");
    }
}
