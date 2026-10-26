package com.smartcattle.core_service.integration.support;

import com.smartcattle.core_service.testsupport.attachment.SupportAttachmentFixture;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties={"app.attachments.enabled=false","app.attachments.storage-max-bytes=0",
        "app.attachments.farm-storage-max-bytes=0"})
class SupportAttachmentDisabledIntegrationTest extends SupportAttachmentFixture {
    @Test void textCreateSendAndReadWorkWhileAttachmentsAreDisabled() throws Exception {
        var created=create("text","Help",null,List.of());
        assertThat(created.getResponse().getStatus()).isEqualTo(201);
        UUID conversation=UUID.fromString(data(created).path("id").asString());
        assertThat(send(actor,conversation,"text-reply","reply",List.of()).getResponse().getStatus()).isEqualTo(201);
        assertThat(messages(actor,conversation).size()).isEqualTo(2);
        assertThat(messages(admin,conversation).get(1).path("attachments").size()).isZero();
        assertThat(send(actor,conversation,"file","text",List.of(UUID.randomUUID())).getResponse().getStatus()).isEqualTo(503);
        assertThat(messages(actor,conversation).size()).isEqualTo(2);
    }
}
