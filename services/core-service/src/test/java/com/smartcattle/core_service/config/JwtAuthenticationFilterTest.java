package com.smartcattle.core_service.config;

import com.smartcattle.core_service.config.properties.AuthCookieProperties;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.MalformedJwtException;
import jakarta.servlet.http.Cookie;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class JwtAuthenticationFilterTest {
    @AfterEach void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @ParameterizedTest
    @CsvSource({"true,5,5,true", "true,5,4,false", "false,5,5,false"})
    void onlyEnabledAccountsWithMatchingTokenVersionAuthenticate(
            boolean enabled, long accountVersion, long tokenVersion, boolean authenticated) throws Exception {
        UUID userId = UUID.randomUUID();
        User user = User.builder().id(userId).enabled(enabled).tokenVersion(accountVersion).build();
        JwtService jwt = mock(JwtService.class);
        UserRepository users = mock(UserRepository.class);
        Claims claims = mock(Claims.class);
        when(jwt.getClaimsFromToken("valid")).thenReturn(claims);
        when(claims.getSubject()).thenReturn(userId.toString());
        when(claims.get("ver", Number.class)).thenReturn(tokenVersion);
        when(claims.get("app_session")).thenReturn(2);
        when(claims.get("auth_origin_generation")).thenReturn(0L);
        when(users.findForAccessToken(userId, 0L)).thenReturn(Optional.of(user));
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/farms/" + UUID.randomUUID());
        request.addHeader("Authorization", "Bearer valid");
        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwt, users);
        AtomicBoolean reached = new AtomicBoolean();
        filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {
            reached.set(true);
            var authentication = SecurityContextHolder.getContext().getAuthentication();
            if (authenticated) {
                assertThat(authentication).isNotNull();
                assertThat(authentication.getPrincipal()).isSameAs(user);
            } else {
                assertThat(authentication).isNull();
            }
        });
        assertThat(reached).isTrue();
    }

    @Test
    void authenticatesFromAccessCookieWhenBearerHeaderIsAbsent() throws Exception {
        UUID userId = UUID.randomUUID();
        User user = User.builder().id(userId).enabled(true).tokenVersion(3).build();
        JwtService jwt = mock(JwtService.class);
        UserRepository users = mock(UserRepository.class);
        Claims claims = mock(Claims.class);
        when(jwt.getClaimsFromToken("cookie-jwt")).thenReturn(claims);
        when(claims.getSubject()).thenReturn(userId.toString());
        when(claims.get("ver", Number.class)).thenReturn(3L);
        when(claims.get("app_session")).thenReturn(2);
        when(claims.get("auth_origin_generation")).thenReturn(0);
        when(users.findForAccessToken(userId, 0L)).thenReturn(Optional.of(user));

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/auth/me");
        request.setCookies(new Cookie("sc_at", "cookie-jwt"));
        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(
                jwt, users, new AuthCookieProperties(false, "sc_at", "sc_rt"));

        AtomicBoolean reached = new AtomicBoolean();
        filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {
            reached.set(true);
            var auth = SecurityContextHolder.getContext().getAuthentication();
            assertThat(auth).isNotNull();
            assertThat(auth.getPrincipal()).isSameAs(user);
            assertThat(req.getAttribute(JwtAuthenticationFilter.AUTH_SOURCE_ATTRIBUTE))
                    .isEqualTo(JwtAuthenticationFilter.AUTH_SOURCE_COOKIE);
        });
        assertThat(reached).isTrue();
    }

    @Test
    void bearerHeaderWinsOverCookieAndInvalidBearerDoesNotFallbackToCookie() throws Exception {
        UUID bearerId = UUID.randomUUID();
        UUID cookieId = UUID.randomUUID();
        User bearerUser = User.builder().id(bearerId).enabled(true).tokenVersion(1).build();
        User cookieUser = User.builder().id(cookieId).enabled(true).tokenVersion(1).build();
        JwtService jwt = mock(JwtService.class);
        UserRepository users = mock(UserRepository.class);
        Claims bearerClaims = mock(Claims.class);
        Claims cookieClaims = mock(Claims.class);
        when(jwt.getClaimsFromToken("bearer-jwt")).thenReturn(bearerClaims);
        when(bearerClaims.getSubject()).thenReturn(bearerId.toString());
        when(bearerClaims.get("ver", Number.class)).thenReturn(1L);
        when(bearerClaims.get("app_session")).thenReturn(2);
        when(bearerClaims.get("auth_origin_generation")).thenReturn(0);
        when(jwt.getClaimsFromToken("cookie-jwt")).thenReturn(cookieClaims);
        when(cookieClaims.getSubject()).thenReturn(cookieId.toString());
        when(cookieClaims.get("ver", Number.class)).thenReturn(1L);
        when(jwt.getClaimsFromToken("bad-bearer")).thenThrow(new MalformedJwtException("bad"));
        when(users.findForAccessToken(bearerId, 0L)).thenReturn(Optional.of(bearerUser));
        when(users.findForAccessToken(cookieId, 0L)).thenReturn(Optional.of(cookieUser));

        var filter = new JwtAuthenticationFilter(jwt, users, new AuthCookieProperties(false, "sc_at", "sc_rt"));

        var both = new MockHttpServletRequest("GET", "/auth/me");
        both.addHeader("Authorization", "Bearer bearer-jwt");
        both.setCookies(new Cookie("sc_at", "cookie-jwt"));
        filter.doFilter(both, new MockHttpServletResponse(), (req, res) -> {
            assertThat(SecurityContextHolder.getContext().getAuthentication().getPrincipal()).isSameAs(bearerUser);
            assertThat(req.getAttribute(JwtAuthenticationFilter.AUTH_SOURCE_ATTRIBUTE))
                    .isEqualTo(JwtAuthenticationFilter.AUTH_SOURCE_BEARER);
        });

        SecurityContextHolder.clearContext();

        var badBearer = new MockHttpServletRequest("GET", "/auth/me");
        badBearer.addHeader("Authorization", "Bearer bad-bearer");
        badBearer.setCookies(new Cookie("sc_at", "cookie-jwt"));
        filter.doFilter(badBearer, new MockHttpServletResponse(), (req, res) -> {
            assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
            assertThat(req.getAttribute(JwtAuthenticationFilter.AUTH_SOURCE_ATTRIBUTE)).isNull();
        });
    }
}
