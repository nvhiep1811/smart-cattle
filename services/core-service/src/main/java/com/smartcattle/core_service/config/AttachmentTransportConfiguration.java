package com.smartcattle.core_service.config;

import com.smartcattle.core_service.config.properties.AttachmentProperties;
import lombok.RequiredArgsConstructor;
import org.apache.coyote.http11.AbstractHttp11Protocol;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Attachment activation also requires finite servlet reads/writes, not just provider deadlines. */
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
@RequiredArgsConstructor
public class AttachmentTransportConfiguration implements WebServerFactoryCustomizer<TomcatServletWebServerFactory> {
    private final AttachmentProperties properties;
    @Override public void customize(TomcatServletWebServerFactory factory) {
        if(!properties.enabled()) return; // Preserve the existing transport when this module is disabled.
        factory.addConnectorCustomizers(connector->{
            if(!(connector.getProtocolHandler() instanceof AbstractHttp11Protocol<?> protocol)) {
                throw new IllegalStateException("Enabled attachments require a bounded HTTP servlet connector");
            }
            int timeout=protocol.getConnectionTimeout();
            if(timeout<=0 || timeout>20000) protocol.setConnectionTimeout(20000);
            protocol.setDisableUploadTimeout(true); // Do not switch body reads to the longer upload timeout.
        });
    }
}
