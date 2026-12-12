package com.smartcattle.core_service.config;

import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class JwtAuthenticationSingleParseTest {
    private static final String SECRET = "synthetic-test-only-signing-key-32-bytes";
    private final JwtService jwt = spy(new JwtService());
    private final UserRepository users = mock(UserRepository.class);
    private final JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwt, users);

    JwtAuthenticationSingleParseTest() {
        ReflectionTestUtils.setField(jwt, "jwtSecret", SECRET);
    }

    @AfterEach void clearContext() { SecurityContextHolder.clearContext(); }

    @Test void verifiesSignatureAndExtractsClaimsExactlyOnce() throws Exception {
        User user = User.builder().id(UUID.randomUUID()).enabled(true).tokenVersion(7).build();
        when(users.findForAccessToken(user.getId(), 0L)).thenReturn(Optional.of(user));
        String token = signed(user.getId().toString(), 7L, SECRET, Instant.now().plusSeconds(60));
        request(token);
        assertThat(SecurityContextHolder.getContext().getAuthentication().getPrincipal()).isSameAs(user);
        verify(jwt, times(1)).getClaimsFromToken(token);
        verifyNoMoreInteractions(jwt);
    }

    @Test void currentDatabaseRoleEnabledStateAndVersionAreRecheckedOnEachRequest() throws Exception {
        User user = User.builder().id(UUID.randomUUID()).enabled(true).tokenVersion(7).build();
        when(users.findForAccessToken(user.getId(), 0L)).thenReturn(Optional.of(user));
        String token = signed(user.getId().toString(), 7L, SECRET, Instant.now().plusSeconds(60));
        request(token);
        assertThat(SecurityContextHolder.getContext().getAuthentication().getAuthorities()).isEmpty();
        user.setPlatformRole(PlatformRole.SUPER_ADMIN);
        SecurityContextHolder.clearContext();
        request(token);
        assertThat(SecurityContextHolder.getContext().getAuthentication().getAuthorities())
                .extracting("authority").containsExactly("ROLE_SUPER_ADMIN");
        user.setEnabled(false);
        SecurityContextHolder.clearContext();
        request(token);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        user.setEnabled(true);
        user.setTokenVersion(8);
        request(token);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        verify(users, times(4)).findForAccessToken(user.getId(), 0L);
    }

    @Test void expiredMalformedAndWronglySignedTokensNeverReachTheDatabase() throws Exception {
        String subject = UUID.randomUUID().toString();
        for (String token : List.of("not-a-jwt",
                signed(subject, 7L, SECRET, Instant.now().minusSeconds(60)),
                signed(subject, 7L, "different-synthetic-signing-key-32-bytes", Instant.now().plusSeconds(60)))) {
            request(token);
            assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        }
        verifyNoInteractions(users);
    }

    @Test void missingVersionUnknownUserAndMalformedSubjectCannotAuthenticate() throws Exception {
        UUID id = UUID.randomUUID();
        when(users.findForAccessToken(id, 0L)).thenReturn(Optional.of(User.builder().id(id).tokenVersion(0).build()));
        for (String token : List.of(signed(id.toString(), null, SECRET, Instant.now().plusSeconds(60)),
                signed(UUID.randomUUID().toString(), 0L, SECRET, Instant.now().plusSeconds(60)),
                signed("not-a-user-id", 0L, SECRET, Instant.now().plusSeconds(60)))) {
            request(token);
            assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        }
    }

    @Test void tokensFromBeforeTheSessionCutoverAreRejectedEvenWithTheRightSignature() throws Exception {
        User user = User.builder().id(UUID.randomUUID()).enabled(true).tokenVersion(7).build();
        when(users.findForAccessToken(user.getId(), 0L)).thenReturn(Optional.of(user));
        String legacy = Jwts.builder().subject(user.getId().toString()).claim("ver", 7L)
                .claim("auth_origin_generation", 0L).expiration(Date.from(Instant.now().plusSeconds(60)))
                .signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8))).compact();
        request(legacy);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test void aSessionStoreOutageCannotAuthenticateASignedToken() throws Exception {
        UUID id = UUID.randomUUID();
        when(users.findForAccessToken(id, 0L)).thenThrow(new IllegalStateException("lookup unavailable"));
        request(signed(id.toString(), 7L, SECRET, Instant.now().plusSeconds(60)));
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test void existingAuthenticationIsNotReparsedOrReplaced() throws Exception {
        var existing = new UsernamePasswordAuthenticationToken("existing", null, List.of());
        SecurityContextHolder.getContext().setAuthentication(existing);
        request("ignored-bearer");
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isSameAs(existing);
        verifyNoInteractions(jwt, users);
    }

    @Test void absentBearerHeaderDoesNotInvokeJwtOrDatabase() throws Exception {
        request(null);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        verifyNoInteractions(jwt, users);
    }

    private void request(String token) throws Exception {
        var request = new MockHttpServletRequest("GET", "/api/v1/farms");
        if (token != null) request.addHeader("Authorization", "Bearer " + token);
        var reached = new boolean[1];
        filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> reached[0] = true);
        assertThat(reached[0]).isTrue();
    }

    private static String signed(String subject, Long version, String secret, Instant expiry) {
        return Jwts.builder().subject(subject).claim("ver", version)
                .claim("app_session", 2).claim("auth_origin_generation", 0L).expiration(Date.from(expiry))
                .signWith(Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8))).compact();
    }
}
