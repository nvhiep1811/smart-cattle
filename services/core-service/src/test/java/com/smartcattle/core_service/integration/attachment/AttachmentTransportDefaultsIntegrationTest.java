package com.smartcattle.core_service.integration.attachment;

import com.smartcattle.core_service.testsupport.attachment.TicketAttachmentFixture;

import org.apache.coyote.http11.AbstractHttp11Protocol;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.tomcat.TomcatWebServer;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.test.annotation.DirtiesContext;
import static org.assertj.core.api.Assertions.assertThat;

/** Enabled attachment transport cannot inherit an infinite/over-budget servlet socket timeout. */
@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={
        "server.address=127.0.0.1","server.tomcat.connection-timeout=-1ms",
        "app.attachments.enabled=true","app.attachments.storage-max-bytes=4294967296",
        "app.attachments.farm-storage-max-bytes=1073741824"})
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
class AttachmentTransportDefaultsIntegrationTest extends TicketAttachmentFixture {
    @Autowired WebServerApplicationContext context;
    @Test void infiniteConnectorTimeoutIsBoundedWhenAttachmentsAreEnabled() {
        var tomcat=(TomcatWebServer)context.getWebServer();
        var protocol=(AbstractHttp11Protocol<?>)tomcat.getTomcat().getConnector().getProtocolHandler();
        assertThat(protocol.getConnectionTimeout()).isEqualTo(20000);
        assertThat(protocol.getDisableUploadTimeout()).isTrue();
    }
}
