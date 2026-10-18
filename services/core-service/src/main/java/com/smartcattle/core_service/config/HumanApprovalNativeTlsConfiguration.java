package com.smartcattle.core_service.config;

import org.apache.catalina.valves.RemoteIpValve;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.boot.web.server.autoconfigure.ServerProperties;
import org.springframework.boot.web.server.autoconfigure.ServerProperties.ForwardHeadersStrategy;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;

/** Fail closed on Boot's explicit or cloud-inferred forwarding; native TLS must not be fabricated by headers. */
@Component
@ConditionalOnExpression("${app.mcp.enabled:false} || ${app.approvals.human.enabled:false}")
public class HumanApprovalNativeTlsConfiguration implements WebServerFactoryCustomizer<TomcatServletWebServerFactory>, Ordered {
    public HumanApprovalNativeTlsConfiguration(ServerProperties properties) {
        if (properties.getForwardHeadersStrategy() != null && properties.getForwardHeadersStrategy() != ForwardHeadersStrategy.NONE)
            throw new IllegalArgumentException("Native human approval requires server.forward-headers-strategy=NONE");
    }
    @Override public int getOrder() { return Ordered.LOWEST_PRECEDENCE; }
    @Override public void customize(TomcatServletWebServerFactory factory) {
        if (factory.getEngineValves().stream().anyMatch(valve -> valve instanceof RemoteIpValve))
            throw new IllegalArgumentException("Native human approval cannot trust a proxy-derived secure scheme; configure forwarding NONE");
    }
}
