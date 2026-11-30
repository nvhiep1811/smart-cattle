package com.smartcattle.core_service.domain.auth.api;

import com.smartcattle.core_service.domain.auth.dto.AuthResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Optional;

/** Public transport contract for issuing, rotating, and clearing HttpOnly web session cookies. */
public interface AuthCookieTransport {
    String TRANSPORT_HEADER = "X-Auth-Transport";
    String TRANSPORT_COOKIE = "cookie";
    String REMEMBER_HEADER = "X-Auth-Remember";

    boolean isCookieTransport(HttpServletRequest request);

    boolean isRememberRequested(HttpServletRequest request);

    boolean hasAnyAuthCookie(HttpServletRequest request);

    Optional<String> readRefreshCookie(HttpServletRequest request);

    AuthResponse writeNewSession(
            HttpServletRequest request,
            HttpServletResponse response,
            AuthResponse session,
            boolean persistent);

    AuthResponse writeRefreshedSession(
            HttpServletRequest request,
            HttpServletResponse response,
            AuthResponse session,
            boolean persistent);

    void clearSessionCookies(HttpServletRequest request, HttpServletResponse response);
}
