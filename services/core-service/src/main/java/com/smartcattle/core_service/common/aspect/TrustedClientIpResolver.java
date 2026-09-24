package com.smartcattle.core_service.common.aspect;

import com.smartcattle.core_service.config.properties.RateLimitProperties;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.web.util.matcher.IpAddressMatcher;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;

/** Resolves forwarded client addresses only from configured reverse proxies. */
@Component
public class TrustedClientIpResolver {

    private final List<IpAddressMatcher> trustedProxyMatchers;

    public TrustedClientIpResolver(RateLimitProperties properties) {
        this.trustedProxyMatchers = Arrays.stream(properties.trustedProxyCidrs().split(","))
                .map(cidr -> cidr.trim())
                .filter(value -> !value.isEmpty())
                .map(this::matcher)
                .toList();
    }

    public String resolve(HttpServletRequest request) {
        String remoteAddress = normalize(request.getRemoteAddr());
        if (!isTrustedProxy(remoteAddress)) {
            return remoteAddress;
        }

        String forwardedAddress = normalize(request.getHeader("X-Real-IP"));
        return isIpLiteral(forwardedAddress) ? forwardedAddress : remoteAddress;
    }

    private IpAddressMatcher matcher(String cidr) {
        try {
            return new IpAddressMatcher(cidr);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("Invalid trusted proxy CIDR: " + cidr, exception);
        }
    }

    private boolean isTrustedProxy(String remoteAddress) {
        return isIpLiteral(remoteAddress)
                && trustedProxyMatchers.stream().anyMatch(matcher -> matcher.matches(remoteAddress));
    }

    private String normalize(String value) {
        return value == null || value.isBlank() ? "unknown" : value.trim();
    }

    private boolean isIpLiteral(String value) {
        if (value == null || value.isBlank()) {
            return false;
        }
        if (value.indexOf(':') >= 0) {
            return value.matches("[0-9A-Fa-f:.]+") && value.indexOf(':') >= 0;
        }
        String[] octets = value.split("\\.", -1);
        if (octets.length != 4) {
            return false;
        }
        for (String octet : octets) {
            try {
                if (octet.isEmpty() || Integer.parseInt(octet) > 255 || Integer.parseInt(octet) < 0) {
                    return false;
                }
            } catch (NumberFormatException exception) {
                return false;
            }
        }
        return true;
    }
}
