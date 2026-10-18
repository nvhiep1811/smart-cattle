package com.smartcattle.core_service.config;

import com.smartcattle.core_service.config.properties.HumanApprovalProperties;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.business_tool.service.HumanApprovalSessionPolicy;
import com.smartcattle.core_service.integration.approval.HumanApprovalSessionFilter;
import com.smartcattle.core_service.integration.mcp.McpOAuthProperties;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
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
                new DefaultListableBeanFactory().getBeanProvider(McpOAuthProperties.class));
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
