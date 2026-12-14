package com.smartcattle.core_service.domain.auth.service;

import com.smartcattle.core_service.common.aspect.TrustedClientIpResolver;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Reads the device of the request that is signing in or refreshing; nothing outside a web request. */
@Component
public class SessionDeviceReader {
    private final TrustedClientIpResolver clientIps;

    public SessionDeviceReader(TrustedClientIpResolver clientIps) {
        this.clientIps = clientIps;
    }

    public SessionDevice current() {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)) {
            return SessionDevice.UNKNOWN;
        }
        HttpServletRequest request = attributes.getRequest();
        String ip = clientIps == null ? request.getRemoteAddr() : clientIps.resolve(request);
        return SessionDevice.of(request.getHeader("User-Agent"), ip);
    }
}
