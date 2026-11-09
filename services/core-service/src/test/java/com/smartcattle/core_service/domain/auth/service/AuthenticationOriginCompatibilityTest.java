package com.smartcattle.core_service.domain.auth.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.config.properties.HumanApprovalProperties;
import com.smartcattle.core_service.domain.auth.api.AuthenticationOrigin;
import com.smartcattle.core_service.domain.farm.api.MembershipSessionAccess;
import com.smartcattle.core_service.domain.auth.dto.AuthenticatedIdentity;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.AuthenticationOriginRepository;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.business_tool.service.HumanApprovalAuthenticationProvider;
import com.smartcattle.core_service.domain.business_tool.service.HumanApprovalSessionPolicy;
import com.smartcattle.core_service.domain.business_tool.spi.HumanApprovalSessionConstraint;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AuthenticationOriginCompatibilityTest {
    private final UUID actor = UUID.randomUUID();
    private final AuthenticatedSessionOriginService origins = new AuthenticatedSessionOriginService(mock(AuthenticationOriginRepository.class));

    @Test void browserProviderRetainsActualLoginGenerationAsPortableScalar() {
        var accounts = mock(AuthService.class);
        when(accounts.authenticatePassword(any())).thenReturn(new AuthenticatedIdentity(actor, 7, 3));
        var authenticated = new HumanApprovalAuthenticationProvider(accounts).authenticate(
                UsernamePasswordAuthenticationToken.unauthenticated("Fixture", "FixturePassword"));
        assertThat(authenticated.getDetails()).isEqualTo("v2:7:3");
        assertThat(origins.from(authenticated)).isEqualTo(new AuthenticationOrigin(actor, 7, 3));
    }

    @Test void browserPolicyAcceptsVersionedDetailsWithoutReinterpretingAccountCounter() {
        var user = User.builder().id(actor).tokenVersion(7).authenticationGeneration(999).build();
        var users = mock(UserRepository.class);
        when(users.findById(actor)).thenReturn(Optional.of(user));
        var policy = new HumanApprovalSessionPolicy(users, new HumanApprovalProperties(true,
                URI.create("https://fixture.example.test"), Duration.ofMinutes(5)),
                new DefaultListableBeanFactory().getBeanProvider(HumanApprovalSessionConstraint.class), origins,
                mock(MembershipSessionAccess.class));
        var browser = browser("v2:7:3");
        assertThat(policy.require(browser).getId()).isEqualTo(actor);
        assertThat(origins.from(browser).generation()).isEqualTo(3);
    }

    @Test void oldScalarBrowserSessionRemainsGenerationZeroNotTheLatestAccountGeneration() {
        assertThat(origins.from(browser("7"))).isEqualTo(new AuthenticationOrigin(actor, 7, 0));
    }

    @Test void restOriginIsPinnedEvenAfterAnotherDeviceLogsIn() {
        var user = User.builder().id(actor).tokenVersion(7).authenticationGeneration(999).build();
        var authentication = UsernamePasswordAuthenticationToken.authenticated(user, null, List.of());
        authentication.setDetails(new AuthenticationOrigin(actor, 7, 3));
        assertThat(origins.from(authentication).generation()).isEqualTo(3);
        authentication.setDetails(null);
        assertThat(origins.from(authentication).generation()).isZero();
    }

    @Test void malformedOrObjectBrowserDetailsAreNeverTreatedAsFreshAuthentication() {
        for (Object details : List.of("v2:7:-1", "v2:7:9223372036854775808", "v2:07:3", "v2:7:3:4",
                new AuthenticatedIdentity(actor, 7, 3))) {
            assertThatThrownBy(() -> origins.from(browser(details))).isInstanceOf(AppException.class);
        }
    }

    @Test void originForAnotherUserOrTokenVersionIsRejected() {
        var user = User.builder().id(actor).tokenVersion(7).build();
        var authentication = UsernamePasswordAuthenticationToken.authenticated(user, null, List.of());
        for (var wrong : List.of(new AuthenticationOrigin(UUID.randomUUID(), 7, 3), new AuthenticationOrigin(actor, 8, 3))) {
            authentication.setDetails(wrong);
            assertThatThrownBy(() -> origins.from(authentication)).isInstanceOf(AppException.class);
        }
    }

    private UsernamePasswordAuthenticationToken browser(Object details) {
        var authorities = List.of(new SimpleGrantedAuthority(HumanApprovalAuthenticationProvider.AUTHORITY));
        // Simple-name collision with the domain User checked by the real session policy.
        var principal = new org.springframework.security.core.userdetails.User(actor.toString(), "", authorities);
        var authentication = UsernamePasswordAuthenticationToken.authenticated(principal, null, authorities);
        authentication.setDetails(details);
        return authentication;
    }
}
