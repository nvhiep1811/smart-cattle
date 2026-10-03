package com.smartcattle.core_service.config;

import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import io.jsonwebtoken.Claims;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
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
        when(jwt.validateToken("valid")).thenReturn(true);
        when(jwt.getUserIdFromToken("valid")).thenReturn(userId.toString());
        when(jwt.getClaimsFromToken("valid")).thenReturn(claims);
        when(claims.get("ver", Number.class)).thenReturn(tokenVersion);
        when(users.findById(userId)).thenReturn(Optional.of(user));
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
}
