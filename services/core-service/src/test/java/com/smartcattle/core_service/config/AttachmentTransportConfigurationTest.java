package com.smartcattle.core_service.config;

import com.smartcattle.core_service.config.properties.AttachmentProperties;
import org.apache.catalina.connector.Connector;
import org.apache.coyote.http11.AbstractHttp11Protocol;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import static org.assertj.core.api.Assertions.assertThat;

class AttachmentTransportConfigurationTest {
    @ParameterizedTest @ValueSource(ints={-1,0,1,1000,20000,60000})
    void enabledTransportCapsInactivityButPreservesShorterConfiguredTimeout(int configured) {
        var factory=new TomcatServletWebServerFactory();
        new AttachmentTransportConfiguration(new AttachmentProperties(true,1,1)).customize(factory);
        var connector=new Connector();
        var protocol=(AbstractHttp11Protocol<?>)connector.getProtocolHandler();
        protocol.setConnectionTimeout(configured);protocol.setDisableUploadTimeout(false);
        factory.getConnectorCustomizers().forEach(customizer->customizer.customize(connector));
        assertThat(protocol.getConnectionTimeout()).isEqualTo(configured<=0?20000:Math.min(configured,20000));
        assertThat(protocol.getDisableUploadTimeout()).isTrue();
    }
    @Test void disabledAttachmentsDoNotAddOrChangeConnectorCustomization() {
        var factory=new TomcatServletWebServerFactory();
        new AttachmentTransportConfiguration(new AttachmentProperties(false,0,0)).customize(factory);
        assertThat(factory.getConnectorCustomizers()).isEmpty();
    }
}
