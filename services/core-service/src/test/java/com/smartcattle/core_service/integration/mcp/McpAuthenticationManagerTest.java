package com.smartcattle.core_service.integration.mcp;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Context;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.Authorized;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.VerifiedToken;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.HttpIdentity;
import com.smartcattle.core_service.domain.mcp.service.McpGrantAccessService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.ProviderNotFoundException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.server.resource.BearerTokenError;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthenticationToken;

import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class McpAuthenticationManagerTest {
    private final McpTokenCodec tokens = mock(McpTokenCodec.class);
    private final McpGrantAccessService grants = mock(McpGrantAccessService.class);
    private final McpAuthenticationManager manager = new McpAuthenticationManager(tokens, grants);
    @AfterEach void clear() { SecurityContextHolder.clearContext(); }
    @Test void nativeBearerAuthenticationBindsCurrentUserAndScopesWithoutSavingACredentialOrSession() {
        User user = User.builder().id(UUID.randomUUID()).password("PRIVATE_PASSWORD").build();
        Context context = new Context(user.getId(), UUID.randomUUID(), "fixture-client", Set.of("mcp.read"));
        var token = new VerifiedToken(UUID.randomUUID(), user.getId(), context.clientId(), context.scopes(), 0);
        when(tokens.decode("fixture-bearer")).thenReturn(token);
        when(grants.authorize(token)).thenReturn(new Authorized(user, context));
        var result = manager.authenticate(new BearerTokenAuthenticationToken("fixture-bearer"));
        assertThat(result.getPrincipal()).isSameAs(user);
        assertThat(result.getCredentials()).isNull();
        assertThat(result.getDetails()).isInstanceOfSatisfying(HttpIdentity.class, identity -> {
            assertThat(identity.context()).isSameAs(context); assertThat(identity.binding()).isSameAs(token);
        });
        assertThat(result.getAuthorities()).extracting("authority").containsExactly("SCOPE_mcp.read");
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(result.toString()).doesNotContain("fixture-bearer", "PRIVATE_PASSWORD");
    }
    @Test void nonBearerCredentialsAndInvalidTokensCannotReachGrantLookup() {
        assertThatThrownBy(() -> manager.authenticate(UsernamePasswordAuthenticationToken.unauthenticated("fixture", "PRIVATE_PASSWORD")))
                .isInstanceOf(ProviderNotFoundException.class);
        when(tokens.decode("invalid-bearer")).thenThrow(new AppException(ErrorCode.UNAUTHORIZED, "PRIVATE_ERROR"));
        assertThatThrownBy(() -> manager.authenticate(new BearerTokenAuthenticationToken("invalid-bearer")))
                .isInstanceOf(OAuth2AuthenticationException.class).hasMessageNotContaining("PRIVATE_ERROR").hasNoCause();
        verifyNoInteractions(grants);
    }
    @ParameterizedTest @EnumSource(value = ErrorCode.class, names = {"FORBIDDEN", "FARM_REAUTHENTICATION_REQUIRED"})
    void currentPermissionDenialKeeps403WithoutExposingInternalDetails(ErrorCode code) {
        var token = new VerifiedToken(UUID.randomUUID(), UUID.randomUUID(), "fixture-client", Set.of("mcp.read"), 0);
        when(tokens.decode("fixture-bearer")).thenReturn(token);
        when(grants.authorize(token)).thenThrow(new AppException(code, "PRIVATE_DENIAL"));
        Throwable thrown = catchThrowable(() -> manager.authenticate(new BearerTokenAuthenticationToken("fixture-bearer")));
        assertThat(thrown).isInstanceOf(OAuth2AuthenticationException.class);
        OAuth2AuthenticationException failure = (OAuth2AuthenticationException) thrown;
        assertThat(failure).isNotNull().hasMessageNotContaining("PRIVATE_DENIAL").hasNoCause();
        assertThat(failure.getError()).isInstanceOf(BearerTokenError.class);
        assertThat(((BearerTokenError) failure.getError()).getHttpStatus()).isEqualTo(HttpStatus.FORBIDDEN);
    }
}
