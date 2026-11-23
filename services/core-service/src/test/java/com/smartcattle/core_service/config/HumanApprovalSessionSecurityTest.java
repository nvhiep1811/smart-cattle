package com.smartcattle.core_service.config;

import com.smartcattle.core_service.config.properties.HumanApprovalProperties;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.api.AuthenticatedSessionOrigins;
import com.smartcattle.core_service.domain.farm.api.MembershipSessionAccess;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.business_tool.service.HumanApprovalSessionPolicy;
import com.smartcattle.core_service.domain.business_tool.spi.HumanApprovalSessionConstraint;
import com.smartcattle.core_service.domain.mcp.service.McpHumanApprovalSessionConstraint;
import com.smartcattle.core_service.integration.approval.HumanApprovalSessionFilter;
import com.smartcattle.core_service.integration.mcp.McpOAuthProperties;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.apache.catalina.valves.RemoteIpValve;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.autoconfigure.ServerProperties;
import org.springframework.boot.web.server.autoconfigure.ServerProperties.ForwardHeadersStrategy;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class HumanApprovalSessionSecurityTest {
    @AfterEach void clearIdentity() { SecurityContextHolder.clearContext(); }

    @Test void oauthConstrainsSessionLifetimeWithoutExtendingTheHumanDeadline() {
        assertThat(policy(null, Duration.ofMinutes(15), oauth("https://core.example.test/api/v1", 5)).ttl()).isEqualTo(Duration.ofMinutes(5));
        assertThat(policy(URI.create("https://core.example.test"), Duration.ofMinutes(8),
                oauth("https://core.example.test/api/v1", 12)).ttl()).isEqualTo(Duration.ofMinutes(8));
        assertThat(policy(URI.create("https://core.example.test"), Duration.ofMinutes(8), null).ttl()).isEqualTo(Duration.ofMinutes(8));
    }

    @Test void approvalOriginFallsBackToOauthButNeverAcceptsConflictingOrigins() {
        assertThat(policy(null, Duration.ofMinutes(15), oauth("https://core.example.test/api/v1", 15)).origin())
                .isEqualTo(URI.create("https://core.example.test"));
        assertThat(policy(URI.create("https://core.example.test"), Duration.ofMinutes(15),
                oauth("https://core.example.test:443/api/v1", 15)).origin()).isEqualTo(URI.create("https://core.example.test"));
        for (String origin : List.of("https://other.example.test", "https://core.example.test:444")) {
            assertThatThrownBy(() -> policy(URI.create(origin), Duration.ofMinutes(15),
                    oauth("https://core.example.test/api/v1", 15)).origin()).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> policy(null, Duration.ofMinutes(15), null).origin()).isInstanceOf(IllegalArgumentException.class);
    }

    private HumanApprovalSessionPolicy policy(URI origin, Duration ttl, McpOAuthProperties oauth) {
        var beans = new DefaultListableBeanFactory();
        if (oauth != null) beans.registerSingleton("oauthConstraint", new McpHumanApprovalSessionConstraint(oauth));
        return new HumanApprovalSessionPolicy(mock(UserRepository.class), new HumanApprovalProperties(false, origin, ttl),
                beans.getBeanProvider(HumanApprovalSessionConstraint.class), mock(AuthenticatedSessionOrigins.class), mock(MembershipSessionAccess.class));
    }

    private McpOAuthProperties oauth(String issuer, int minutes) {
        return new McpOAuthProperties(URI.create(issuer), URI.create(issuer + "/mcp"), Path.of("fixture.pem"), "fixture-key",
                List.of(new McpOAuthProperties.Client("fixture", "Fixture", Set.of(URI.create("https://client.example.test/callback")),
                        Set.of("mcp.read"))), Duration.ofMinutes(minutes));
    }

    @Test void explicitOrCloudInferredForwardingCannotFabricateNativeTls() {
        for (var strategy : List.of(ForwardHeadersStrategy.FRAMEWORK, ForwardHeadersStrategy.NATIVE)) {
            var properties = new ServerProperties(); properties.setForwardHeadersStrategy(strategy);
            assertThatThrownBy(() -> new HumanApprovalNativeTlsConfiguration(properties)).isInstanceOf(IllegalArgumentException.class);
        }
        var properties = new ServerProperties(); properties.setForwardHeadersStrategy(ForwardHeadersStrategy.NONE);
        var configuration = new HumanApprovalNativeTlsConfiguration(properties);
        var factory = new TomcatServletWebServerFactory();
        assertThatCode(() -> configuration.customize(factory)).doesNotThrowAnyException();
        factory.addEngineValves(new RemoteIpValve());
        assertThatThrownBy(() -> configuration.customize(factory)).isInstanceOf(IllegalArgumentException.class);
    }
    private HumanApprovalSessionFilter filter() {
        UUID id = UUID.randomUUID(); User user = new User(); user.setId(id); user.setEnabled(true); user.setEmailVerified(true); user.setTokenVersion(7);
        var users = mock(UserRepository.class); when(users.findById(id)).thenReturn(Optional.of(user));
        var policy = new HumanApprovalSessionPolicy(users, new HumanApprovalProperties(true, URI.create("https://core.example.test"), Duration.ofMinutes(15)),
                new DefaultListableBeanFactory().getBeanProvider(HumanApprovalSessionConstraint.class),
                mock(AuthenticatedSessionOrigins.class), mock(MembershipSessionAccess.class));
        var authorities = List.of(new SimpleGrantedAuthority("HUMAN_APPROVAL_BROWSER"));
        // Necessary simple-name collision with the domain User whose current status is checked by the real policy.
        var principal = new org.springframework.security.core.userdetails.User(id.toString(), "", authorities);
        var authentication = UsernamePasswordAuthenticationToken.authenticated(principal, null, authorities); authentication.setDetails("7");
        SecurityContextHolder.getContext().setAuthentication(authentication);
        return new HumanApprovalSessionFilter(policy);
    }
    @Test void expiredOrFutureLoginInvalidatesTheSessionInsteadOfRefreshingItsDeadline() throws Exception {
        for (Instant login : List.of(Instant.now().minus(Duration.ofMinutes(16)), Instant.now().plusSeconds(60))) {
            var filter = filter(); var session = new MockHttpSession(); session.setAttribute(HumanApprovalSessionPolicy.LOGIN_AT, login);
            var request = new MockHttpServletRequest("GET", "/approvals/login"); request.setSession(session);
            filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> { });
            assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull(); assertThat(session.isInvalid()).isTrue();
        }
    }
    @Test void readingAValidPageDoesNotRefreshAbsoluteLoginAndClampsIdleLifetime() throws Exception {
        var filter = filter(); var session = new MockHttpSession(); Instant login = Instant.now().minusSeconds(60);
        session.setAttribute(HumanApprovalSessionPolicy.LOGIN_AT, login); session.setMaxInactiveInterval(1800);
        var request = new MockHttpServletRequest("GET", "/approvals/login"); request.setSession(session);
        filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> { });
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNotNull(); assertThat(session.isInvalid()).isFalse();
        assertThat(session.getMaxInactiveInterval()).isEqualTo(900); assertThat(session.getAttribute(HumanApprovalSessionPolicy.LOGIN_AT)).isEqualTo(login);
    }
}
