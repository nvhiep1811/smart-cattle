package com.smartcattle.core_service.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.config.properties.AuthCookieProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UriUtils;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Stateless CSRF gate for cookie-authenticated web sessions and cookie session mutations.
 * Pure Bearer clients (mobile/API) bypass this filter; cookie requests must present both
 * X-Auth-Transport: cookie and a same-host trusted Origin (never sibling allowed origins such as
 * the marketing site) with Fetch Metadata matching same-origin when present.
 */
public class WebCookieCsrfFilter extends OncePerRequestFilter {

    private static final String TRANSPORT_HEADER = "X-Auth-Transport";
    private static final String TRANSPORT_COOKIE = "cookie";
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");
    private static final Set<String> REFRESH_COOKIE_PATHS = Set.of("/auth/refresh", "/auth/logout");

    private final ObjectMapper objectMapper;
    private final AuthCookieProperties cookieProperties;
    private final Set<String> allowedOrigins;

    public WebCookieCsrfFilter(
            ObjectMapper objectMapper,
            AuthCookieProperties cookieProperties,
            Collection<String> allowedOrigins) {
        this.objectMapper = objectMapper;
        this.cookieProperties = cookieProperties;
        this.allowedOrigins = allowedOrigins == null ? Set.of() : allowedOrigins.stream()
                .map(WebCookieCsrfFilter::normalizeOrigin)
                .filter(Objects::nonNull)
                .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        String method = request.getMethod();
        if (method == null || SAFE_METHODS.contains(method.toUpperCase(Locale.ROOT))) {
            filterChain.doFilter(request, response);
            return;
        }

        if (!requiresCsrfCheck(request)) {
            filterChain.doFilter(request, response);
            return;
        }

        if (!TRANSPORT_COOKIE.equalsIgnoreCase(request.getHeader(TRANSPORT_HEADER))
                || !hasTrustedOrigin(request)) {
            response.setStatus(HttpStatus.FORBIDDEN.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            objectMapper.writeValue(response.getOutputStream(), ApiResponse.error(ErrorCode.FORBIDDEN));
            return;
        }

        filterChain.doFilter(request, response);
    }

    private boolean requiresCsrfCheck(HttpServletRequest request) {
        if (JwtAuthenticationFilter.AUTH_SOURCE_COOKIE.equals(
                request.getAttribute(JwtAuthenticationFilter.AUTH_SOURCE_ATTRIBUTE))) {
            return true;
        }
        if (TRANSPORT_COOKIE.equalsIgnoreCase(request.getHeader(TRANSPORT_HEADER))) {
            return true;
        }
        String authHeader = request.getHeader("Authorization");
        boolean hasBearer = authHeader != null && authHeader.startsWith("Bearer ");
        if (!hasBearer && REFRESH_COOKIE_PATHS.contains(requestPath(request))
                && hasCookie(request, cookieProperties.refreshName())) {
            return true;
        }
        return false;
    }

    private boolean hasTrustedOrigin(HttpServletRequest request) {
        String fetchSite = request.getHeader("Sec-Fetch-Site");
        if (fetchSite != null && !"same-origin".equalsIgnoreCase(fetchSite.trim())) {
            return false;
        }
        String rawOrigin = request.getHeader("Origin");
        if (rawOrigin != null) {
            if (rawOrigin.isBlank() || "null".equalsIgnoreCase(rawOrigin.trim())) {
                return false;
            }
            ParsedOrigin origin = parseOrigin(rawOrigin);
            if (origin == null) {
                return false;
            }
            if (cookieProperties.secure() && !"https".equals(origin.scheme())) {
                return false;
            }
            String requestHost = request.getServerName();
            if (requestHost == null || !origin.host().equalsIgnoreCase(requestHost.trim())) {
                return false;
            }
            if (allowedOrigins.contains(origin.normalized())) {
                return true;
            }
            String sameOrigin = requestOrigin(request);
            return sameOrigin != null && sameOrigin.equals(origin.normalized());
        }
        return fetchSite != null && "same-origin".equalsIgnoreCase(fetchSite.trim());
    }

    private static boolean hasCookie(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null || name == null || name.isBlank()) {
            return false;
        }
        for (Cookie cookie : cookies) {
            if (name.equals(cookie.getName()) && cookie.getValue() != null && !cookie.getValue().isBlank()) {
                return true;
            }
        }
        return false;
    }

    private static String requestPath(HttpServletRequest request) {
        String requestUri = Objects.requireNonNullElse(request.getRequestURI(), "");
        String contextPath = Objects.requireNonNullElse(request.getContextPath(), "");
        String path = !contextPath.isEmpty() && requestUri.startsWith(contextPath)
                ? requestUri.substring(contextPath.length())
                : requestUri;
        return UriUtils.decode(path, StandardCharsets.UTF_8);
    }

    private static String requestOrigin(HttpServletRequest request) {
        String scheme = request.getScheme();
        String host = request.getServerName();
        int port = request.getServerPort();
        if (scheme == null || host == null || host.isBlank()) {
            return null;
        }
        String lowerScheme = scheme.toLowerCase(Locale.ROOT);
        String lowerHost = host.toLowerCase(Locale.ROOT);
        boolean defaultPort = ("http".equals(lowerScheme) && port == 80)
                || ("https".equals(lowerScheme) && port == 443)
                || port <= 0;
        return defaultPort ? lowerScheme + "://" + lowerHost : lowerScheme + "://" + lowerHost + ":" + port;
    }

    private record ParsedOrigin(String scheme, String host, String normalized) {}

    private static ParsedOrigin parseOrigin(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            URI uri = URI.create(raw.trim());
            if (uri.getScheme() == null || uri.getHost() == null || uri.getUserInfo() != null) {
                return null;
            }
            String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            int port = uri.getPort();
            boolean defaultPort = ("http".equals(scheme) && port == 80)
                    || ("https".equals(scheme) && port == 443)
                    || port < 0;
            String normalized = defaultPort ? scheme + "://" + host : scheme + "://" + host + ":" + port;
            return new ParsedOrigin(scheme, host, normalized);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private static String normalizeOrigin(String raw) {
        ParsedOrigin parsed = parseOrigin(raw);
        return parsed == null ? null : parsed.normalized();
    }
}
