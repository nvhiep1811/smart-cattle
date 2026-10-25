package com.smartcattle.core_service.integration.mcp;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.dto.AuthenticatedIdentity;
import com.smartcattle.core_service.domain.auth.dto.PasswordLoginRequest;
import com.smartcattle.core_service.domain.auth.service.AuthService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class McpBrowserAuthenticationProviderTest {
    private final AuthService accounts = mock(AuthService.class);
    private final McpBrowserAuthenticationProvider provider = new McpBrowserAuthenticationProvider(accounts);

    @Test void browserLoginUsesSharedPasswordPolicyWithoutIssuingAnApplicationToken() {
        UUID id = UUID.randomUUID();
        when(accounts.authenticatePassword(any())).thenAnswer(call -> {
            PasswordLoginRequest request = call.getArgument(0);
            assertThat(request.getUsernameOrEmail()).isEqualTo("owner");
            assertThat(request.getPassword()).isEqualTo("PRIVATE_PASSWORD");
            return new AuthenticatedIdentity(id, 7);
        });
        var result = provider.authenticate(UsernamePasswordAuthenticationToken.unauthenticated("owner", "PRIVATE_PASSWORD"));
        assertThat(result.getName()).isEqualTo(id.toString());
        assertThat(result.getCredentials()).isNull();
        assertThat(result.getDetails()).isEqualTo("7"); // Portable scalar for the native authorization-service mapper.
        assertThat(result.getAuthorities()).extracting("authority").containsExactly("HUMAN_APPROVAL_BROWSER");
        assertThat(result.toString()).doesNotContain("PRIVATE_PASSWORD");
        var submitted = ArgumentCaptor.forClass(PasswordLoginRequest.class);
        verify(accounts).authenticatePassword(submitted.capture());
        assertThat(submitted.getValue().getUsernameOrEmail()).isEqualTo("owner");
        assertThat(submitted.getValue().getPassword()).isNull(); // Cleared immediately after shared authentication.
        verifyNoMoreInteractions(accounts);
    }

    @Test void sharedFailuresDoNotExposeAccountStatusOrInternalMessages() {
        when(accounts.authenticatePassword(any())).thenThrow(new AppException(ErrorCode.INVALID_CREDENTIALS, "PRIVATE_REASON"));
        assertThatThrownBy(() -> provider.authenticate(UsernamePasswordAuthenticationToken.unauthenticated("owner", "secret")))
                .isInstanceOf(BadCredentialsException.class).hasMessageNotContaining("PRIVATE_REASON").hasNoCause();
    }

    @Test void malformedAndOversizedFormValuesNeverReachAccountLookup() {
        for (String name : new String[]{"", " ", "x".repeat(255)}) {
            assertThatThrownBy(() -> provider.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(name, "secret")))
                    .isInstanceOf(BadCredentialsException.class);
        }
        assertThatThrownBy(() -> provider.authenticate(UsernamePasswordAuthenticationToken.unauthenticated("owner", "x".repeat(129))))
                .isInstanceOf(BadCredentialsException.class);
        verifyNoInteractions(accounts);
    }
}
