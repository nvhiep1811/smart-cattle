package com.smartcattle.core_service.config.properties;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.approvals.human")
public record HumanApprovalProperties(boolean enabled, URI origin, Duration sessionTtl) {
    public HumanApprovalProperties {
        if (origin != null && origin.toString().isBlank()) origin = null;
        sessionTtl = sessionTtl == null ? Duration.ofMinutes(15) : sessionTtl;
        if (sessionTtl.compareTo(Duration.ofSeconds(1)) < 0 || sessionTtl.compareTo(Duration.ofMinutes(15)) > 0
                || enabled && origin == null || origin != null && (!"https".equals(origin.getScheme()) || origin.getHost() == null
                    || origin.getUserInfo() != null || origin.getRawQuery() != null || origin.getFragment() != null
                    || !origin.equals(origin.normalize()) || origin.toString().contains("%") || origin.getPort() == 0
                    || origin.getPort() > 65535 || origin.getPort() < -1
                    || !(origin.getRawPath().isEmpty() || origin.getRawPath().equals("/"))))
            throw new IllegalArgumentException("Human approvals require a canonical HTTPS origin and session lifetime within 15 minutes");
    }
    @Override public String toString() { return "HumanApprovalProperties[REDACTED]"; }
}
