package com.smartcattle.core_service.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.config.properties.AuthCookieProperties;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

class WebCookieCsrfFilterTest {
    private final WebCookieCsrfFilter filter = new WebCookieCsrfFilter(
            new ObjectMapper(),
            new AuthCookieProperties(false, "sc_at", "sc_rt"),
            List.of("https://smartcattle.id.vn", "https://app.smartcattle.id.vn", "https://admin.smartcattle.id.vn"));

    @Test
    void safeMethodsAlwaysPassEvenWithCookieAuth() throws Exception {
        var req = new MockHttpServletRequest("GET", "/api/v1/auth/me");
        req.setContextPath("/api/v1");
        req.setAttribute(JwtAuthenticationFilter.AUTH_SOURCE_ATTRIBUTE, JwtAuthenticationFilter.AUTH_SOURCE_COOKIE);
        assertAllowed(req);
    }

    @Test
    void pureBearerUnsafeRequestBypassesCsrfChecks() throws Exception {
        var req = new MockHttpServletRequest("POST", "/api/v1/cattle");
        req.setContextPath("/api/v1");
        req.addHeader("Authorization", "Bearer mobile-jwt");
        req.setAttribute(JwtAuthenticationFilter.AUTH_SOURCE_ATTRIBUTE, JwtAuthenticationFilter.AUTH_SOURCE_BEARER);
        assertAllowed(req);
    }

    @Test
    void cookieAuthenticatedPostRequiresTransportHeaderAndAllowedOrigin() throws Exception {
        var missingHeader = cookiePost("/api/v1/cattle");
        missingHeader.addHeader("Origin", "https://app.smartcattle.id.vn");
        assertForbidden(missingHeader);

        var evilOrigin = cookiePost("/api/v1/cattle");
        evilOrigin.addHeader("X-Auth-Transport", "cookie");
        evilOrigin.addHeader("Origin", "https://evil.example");
        assertForbidden(evilOrigin);

        var nullOrigin = cookiePost("/api/v1/cattle");
        nullOrigin.addHeader("X-Auth-Transport", "cookie");
        nullOrigin.addHeader("Origin", "null");
        assertForbidden(nullOrigin);

        var allowedOrigin = cookiePost("/api/v1/cattle");
        allowedOrigin.addHeader("X-Auth-Transport", "cookie");
        allowedOrigin.addHeader("Origin", "https://app.smartcattle.id.vn");
        assertAllowed(allowedOrigin);
    }

    @Test
    void sameOriginMatchesRequestHostForSingleHostStaging() throws Exception {
        var staging = cookiePost("/api/v1/cattle");
        staging.setScheme("https");
        staging.setServerName("staging.example.test");
        staging.setServerPort(443);
        staging.addHeader("X-Auth-Transport", "cookie");
        staging.addHeader("Origin", "https://staging.example.test");
        assertAllowed(staging);
    }

    @Test
    void absentOriginRequiresSecFetchSiteSameOrigin() throws Exception {
        var devProxySameOrigin = cookiePost("/api/v1/auth/login");
        devProxySameOrigin.addHeader("X-Auth-Transport", "cookie");
        devProxySameOrigin.addHeader("Sec-Fetch-Site", "same-origin");
        assertAllowed(devProxySameOrigin);

        var crossSite = cookiePost("/api/v1/auth/login");
        crossSite.addHeader("X-Auth-Transport", "cookie");
        crossSite.addHeader("Sec-Fetch-Site", "cross-site");
        assertForbidden(crossSite);

        var missingBoth = cookiePost("/api/v1/auth/login");
        missingBoth.addHeader("X-Auth-Transport", "cookie");
        assertForbidden(missingBoth);
    }

    @Test
    void rejectsSiblingAllowedOriginsAndCrossOriginFetchMetadata() throws Exception {
        // Landing page (allowed in CORS for public GET /service-plans) must NOT post cookies to app.*
        var fromLandingWithFetchMeta = cookiePost("/api/v1/cattle");
        fromLandingWithFetchMeta.addHeader("X-Auth-Transport", "cookie");
        fromLandingWithFetchMeta.addHeader("Origin", "https://smartcattle.id.vn");
        fromLandingWithFetchMeta.addHeader("Sec-Fetch-Site", "same-site");
        assertForbidden(fromLandingWithFetchMeta);

        var fromLandingNoFetchMeta = cookiePost("/api/v1/cattle");
        fromLandingNoFetchMeta.addHeader("X-Auth-Transport", "cookie");
        fromLandingNoFetchMeta.addHeader("Origin", "https://smartcattle.id.vn");
        assertForbidden(fromLandingNoFetchMeta);

        // Admin portal must NOT post cookies cross-host to app.*
        var fromAdmin = cookiePost("/api/v1/cattle");
        fromAdmin.addHeader("X-Auth-Transport", "cookie");
        fromAdmin.addHeader("Origin", "https://admin.smartcattle.id.vn");
        fromAdmin.addHeader("Sec-Fetch-Site", "same-site");
        assertForbidden(fromAdmin);

        // Matching host but non-same-origin Sec-Fetch-Site is also rejected
        var mismatchedFetchSite = cookiePost("/api/v1/cattle");
        mismatchedFetchSite.addHeader("X-Auth-Transport", "cookie");
        mismatchedFetchSite.addHeader("Origin", "https://app.smartcattle.id.vn");
        mismatchedFetchSite.addHeader("Sec-Fetch-Site", "same-site");
        assertForbidden(mismatchedFetchSite);

        // Matching host behind HTTPS gateway (internal Core sees http) with secure cookies rejects http Origin
        var prodFilter = new WebCookieCsrfFilter(
                new ObjectMapper(),
                new AuthCookieProperties(true, "__Secure-sc_at", "__Secure-sc_rt"),
                List.of("https://smartcattle.id.vn", "https://app.smartcattle.id.vn", "https://admin.smartcattle.id.vn"));
        var httpDowngrade = cookiePost("/api/v1/cattle");
        httpDowngrade.setScheme("http");
        httpDowngrade.setServerPort(80);
        httpDowngrade.addHeader("X-Auth-Transport", "cookie");
        httpDowngrade.addHeader("Origin", "http://app.smartcattle.id.vn");
        assertForbidden(prodFilter, httpDowngrade);

        // Matching HTTPS Origin behind reverse proxy TLS termination passes
        var prodSameHost = cookiePost("/api/v1/cattle");
        prodSameHost.setScheme("http");
        prodSameHost.setServerPort(80);
        prodSameHost.addHeader("X-Auth-Transport", "cookie");
        prodSameHost.addHeader("Origin", "https://app.smartcattle.id.vn");
        prodSameHost.addHeader("Sec-Fetch-Site", "same-origin");
        assertAllowed(prodFilter, prodSameHost);
    }

    @Test
    void refreshAndLogoutWithRefreshCookieCannotBypassCsrfByOmittingTransportHeader() throws Exception {
        for (String uri : List.of("/api/v1/auth/refresh", "/api/v1/auth/logout")) {
            var forged = new MockHttpServletRequest("POST", uri);
            forged.setContextPath("/api/v1");
            forged.setServerName("app.smartcattle.id.vn");
            forged.setCookies(new Cookie("sc_rt", "victim-rt"));
            forged.addHeader("Origin", "https://evil.example");
            assertForbidden(forged);
        }
    }

    private MockHttpServletRequest cookiePost(String uri) {
        var req = new MockHttpServletRequest("POST", uri);
        req.setContextPath("/api/v1");
        req.setServerName("app.smartcattle.id.vn");
        req.setAttribute(JwtAuthenticationFilter.AUTH_SOURCE_ATTRIBUTE, JwtAuthenticationFilter.AUTH_SOURCE_COOKIE);
        return req;
    }

    private void assertAllowed(MockHttpServletRequest req) throws Exception {
        assertAllowed(filter, req);
    }

    private void assertAllowed(WebCookieCsrfFilter targetFilter, MockHttpServletRequest req) throws Exception {
        var res = new MockHttpServletResponse();
        var reached = new AtomicBoolean(false);
        targetFilter.doFilter(req, res, (r, s) -> reached.set(true));
        assertThat(reached).isTrue();
        assertThat(res.getStatus()).isEqualTo(200);
    }

    private void assertForbidden(MockHttpServletRequest req) throws Exception {
        assertForbidden(filter, req);
    }

    private void assertForbidden(WebCookieCsrfFilter targetFilter, MockHttpServletRequest req) throws Exception {
        var res = new MockHttpServletResponse();
        var reached = new AtomicBoolean(false);
        targetFilter.doFilter(req, res, (r, s) -> reached.set(true));
        assertThat(reached).isFalse();
        assertThat(res.getStatus()).isEqualTo(403);
        assertThat(res.getContentAsString()).contains("FORBIDDEN");
    }
}
