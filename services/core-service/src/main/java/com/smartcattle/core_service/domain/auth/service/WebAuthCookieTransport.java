package com.smartcattle.core_service.domain.auth.service;

import com.smartcattle.core_service.config.properties.AuthCookieProperties;
import com.smartcattle.core_service.domain.auth.api.AuthCookieTransport;
import com.smartcattle.core_service.domain.auth.dto.AuthResponse;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
class WebAuthCookieTransport implements AuthCookieTransport {

    private static final String DEFAULT_CONTEXT_PATH = "/api/v1";

    private final AuthCookieProperties cookieProperties;
    private final JwtService jwtService;
    private final AuthService authService;

    @Override
    public boolean isCookieTransport(HttpServletRequest request) {
        return request != null && TRANSPORT_COOKIE.equalsIgnoreCase(request.getHeader(TRANSPORT_HEADER));
    }

    @Override
    public boolean isRememberRequested(HttpServletRequest request) {
        if (request == null) {
            return true;
        }
        String raw = request.getHeader(REMEMBER_HEADER);
        return raw == null || !"false".equalsIgnoreCase(raw.trim());
    }

    @Override
    public boolean hasAnyAuthCookie(HttpServletRequest request) {
        return readCookie(request, cookieProperties.accessName()).isPresent()
                || readCookie(request, cookieProperties.refreshName()).isPresent();
    }

    @Override
    public Optional<String> readRefreshCookie(HttpServletRequest request) {
        return readCookie(request, cookieProperties.refreshName());
    }

    @Override
    public AuthResponse writeNewSession(
            HttpServletRequest request,
            HttpServletResponse response,
            AuthResponse session,
            boolean persistent) {
        if (!isCookieTransport(request)) {
            return session;
        }
        // Atomically retire any prior cookie family on the same browser only after the new session succeeded.
        readRefreshCookie(request)
                .filter(previous -> !previous.equals(session.getRefreshToken()))
                .ifPresent(previous -> {
                    try {
                        authService.logout(previous);
                    } catch (RuntimeException ex) {
                        log.warn("Failed to revoke superseded refresh cookie family: {}", ex.getClass().getSimpleName());
                    }
                });
        writeCookies(request, response, session, persistent);
        return sanitized(session);
    }

    @Override
    public AuthResponse writeRefreshedSession(
            HttpServletRequest request,
            HttpServletResponse response,
            AuthResponse session,
            boolean persistent) {
        if (!isCookieTransport(request)) {
            return session;
        }
        writeCookies(request, response, session, persistent);
        return sanitized(session);
    }

    @Override
    public void clearSessionCookies(HttpServletRequest request, HttpServletResponse response) {
        String basePath = basePath(request);
        response.addHeader(HttpHeaders.SET_COOKIE,
                buildCookie(cookieProperties.accessName(), "", basePath, Duration.ZERO).toString());
        response.addHeader(HttpHeaders.SET_COOKIE,
                buildCookie(cookieProperties.refreshName(), "", basePath + "/auth", Duration.ZERO).toString());
    }

    private void writeCookies(
            HttpServletRequest request,
            HttpServletResponse response,
            AuthResponse session,
            boolean persistent) {
        String basePath = basePath(request);
        Duration accessMaxAge = persistent ? Duration.ofMillis(jwtService.getJwtExpirationMs()) : null;
        Duration refreshMaxAge = persistent ? Duration.ofMillis(jwtService.getJwtRefreshExpirationMs()) : null;
        response.addHeader(HttpHeaders.SET_COOKIE,
                buildCookie(cookieProperties.accessName(), session.getToken(), basePath, accessMaxAge).toString());
        response.addHeader(HttpHeaders.SET_COOKIE,
                buildCookie(cookieProperties.refreshName(), session.getRefreshToken(), basePath + "/auth", refreshMaxAge)
                        .toString());
    }

    private ResponseCookie buildCookie(String name, String value, String path, Duration maxAge) {
        ResponseCookie.ResponseCookieBuilder builder = ResponseCookie.from(name, value == null ? "" : value)
                .httpOnly(true)
                .secure(cookieProperties.secure())
                .sameSite("Strict")
                .path(path);
        if (maxAge != null) {
            builder.maxAge(maxAge);
        }
        return builder.build();
    }

    private static AuthResponse sanitized(AuthResponse session) {
        return AuthResponse.builder()
                .token(null)
                .refreshToken(null)
                .tokenType("Cookie")
                .user(session.getUser())
                .build();
    }

    private static String basePath(HttpServletRequest request) {
        String contextPath = request == null ? null : request.getContextPath();
        return (contextPath == null || contextPath.isBlank()) ? DEFAULT_CONTEXT_PATH : contextPath;
    }

    private static Optional<String> readCookie(HttpServletRequest request, String name) {
        if (request == null || name == null || name.isBlank()) {
            return Optional.empty();
        }
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return Optional.empty();
        }
        for (Cookie cookie : cookies) {
            if (name.equals(cookie.getName()) && cookie.getValue() != null && !cookie.getValue().isBlank()) {
                return Optional.of(cookie.getValue());
            }
        }
        return Optional.empty();
    }
}
