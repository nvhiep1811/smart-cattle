package com.smartcattle.core_service.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class JwtAuthenticationFilterTest {
    @Test void failedPasswordChangeDenialResponseNeverRunsProtectedChain() throws Exception {
        UUID userId = UUID.randomUUID();
        User user = User.builder().id(userId).enabled(true).mustChangePassword(true).build();
        JwtService jwt = mock(JwtService.class);
        UserRepository users = mock(UserRepository.class);
        Claims claims = mock(Claims.class);
        HttpServletResponse response = mock(HttpServletResponse.class);
        FilterChain chain = mock(FilterChain.class);
        when(jwt.validateToken("valid")).thenReturn(true);
        when(jwt.getUserIdFromToken("valid")).thenReturn(userId.toString());
        when(jwt.getClaimsFromToken("valid")).thenReturn(claims);
        when(claims.get("ver", Number.class)).thenReturn(0L);
        when(users.findById(userId)).thenReturn(Optional.of(user));
        when(response.getOutputStream()).thenThrow(new IOException("write failed"));
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/farms/" + UUID.randomUUID());
        request.addHeader("Authorization", "Bearer valid");
        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwt, users, new ObjectMapper());

        assertThatThrownBy(() -> filter.doFilter(request, response, chain))
                .isInstanceOf(IOException.class);
        verifyNoInteractions(chain);
    }
}
