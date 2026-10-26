package com.smartcattle.core_service.config;

import com.smartcattle.core_service.integration.mcp.McpTlsProperties;
import lombok.RequiredArgsConstructor;
import org.apache.catalina.connector.Connector;
import org.apache.coyote.http11.AbstractHttp11Protocol;
import org.apache.tomcat.util.net.SSLHostConfig;
import org.apache.tomcat.util.net.SSLHostConfigCertificate;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.stereotype.Component;

@Component @RequiredArgsConstructor
@ConditionalOnProperty(name = {"app.mcp.enabled", "app.mcp.tls.enabled"}, havingValue = "true")
public class McpTlsConfiguration implements WebServerFactoryCustomizer<TomcatServletWebServerFactory> {
    private final McpTlsProperties properties;
    @Override public void customize(TomcatServletWebServerFactory factory) {
        if (properties.port() == factory.getPort()) throw new IllegalArgumentException("MCP TLS port must differ from the existing connector");
        var connector = new Connector(); connector.setPort(properties.port()); connector.setScheme("https"); connector.setSecure(true);
        if (!(connector.getProtocolHandler() instanceof AbstractHttp11Protocol<?> protocol))
            throw new IllegalStateException("MCP TLS requires a supported servlet connector");
        protocol.setSSLEnabled(true); protocol.setAddress(factory.getAddress()); protocol.setConnectionTimeout(10000); protocol.setDisableUploadTimeout(true);
        var ssl = new SSLHostConfig(); ssl.setProtocols("TLSv1.3,TLSv1.2");
        var certificate = new SSLHostConfigCertificate(ssl, SSLHostConfigCertificate.Type.UNDEFINED);
        certificate.setCertificateKeystoreFile(properties.keyStoreFile().toString()); certificate.setCertificateKeystoreType("PKCS12");
        certificate.setCertificateKeystorePassword(properties.keyStorePassword()); ssl.addCertificate(certificate);
        connector.addSslHostConfig(ssl); factory.addAdditionalConnectors(connector);
    }
}
