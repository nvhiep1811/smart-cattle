package com.smartcattle.core_service.config;

import com.smartcattle.core_service.common.aspect.TrustedClientIpResolver;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.config.properties.HumanApprovalProperties;
import com.smartcattle.core_service.config.properties.RateLimitProperties;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.api.AuthenticatedSessionOrigins;
import com.smartcattle.core_service.domain.farm.api.MembershipSessionAccess;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.AuthService;
import com.smartcattle.core_service.domain.business_tool.service.HumanApprovalAuthenticationProvider;
import com.smartcattle.core_service.domain.business_tool.service.HumanApprovalSessionPolicy;
import com.smartcattle.core_service.domain.business_tool.spi.HumanApprovalSessionConstraint;
import com.smartcattle.core_service.integration.approval.HumanApprovalRateLimiter;
import com.smartcattle.core_service.integration.mcp.McpOAuthBoundaryFilter;
import com.smartcattle.core_service.integration.mcp.McpOAuthProperties;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Real native browser chain, boundary filters, session policy and Redis limiter.
 * Redis admission is doubled at the external script boundary; this does not prove Lua/concurrency.
 * The small content endpoints only expose whether the real security chain admitted a request.
 */
@ExtendWith(SpringExtension.class)
@WebAppConfiguration
@TestPropertySource(properties = {"app.mcp.enabled=true", "app.approvals.human.enabled=true"})
@ContextConfiguration(classes = HumanBrowserRequestThrottleTest.Fixture.class)
class HumanBrowserRequestThrottleTest {
    @Autowired WebApplicationContext context;
    @Autowired StringRedisTemplate redis;
    @Autowired UserRepository users;
    @Autowired AuthService accounts;
    @Autowired Pages pages;
    private final Map<String, Integer> windows = new HashMap<>();
    private MockMvc mvc;
    private User actor;

    @BeforeEach void setUp() {
        reset(redis, users, accounts);
        windows.clear(); pages.mutations = 0;
        actor = User.builder().id(UUID.randomUUID()).username("fixture").email("fixture@example.invalid")
                .tokenVersion(7).build();
        when(users.findById(any())).thenReturn(Optional.of(actor));
        when(accounts.authenticatePassword(any())).thenThrow(new AppException(ErrorCode.INVALID_CREDENTIALS));
        when(redis.execute(any(), anyList(), any(Object[].class))).thenAnswer(call -> {
            List<String> keys = call.getArgument(1);
            int limit = Integer.parseInt(call.getArgument(2));
            if (keys.stream().anyMatch(key -> windows.getOrDefault(key, 0) >= limit)) return 0L;
            keys.forEach(key -> windows.merge(key, 1, Integer::sum));
            return 1L;
        });
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(new HumanApprovalBoundaryFilter(context.getBean(HumanApprovalSessionPolicy.class)),
                        new McpOAuthBoundaryFilter(context.getBean(McpOAuthProperties.class)))
                .apply(springSecurity()).build();
    }
    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    @Test void freshIdentifiersAndLegacyLoginAliasShareOneSourceIpBudget() throws Exception {
        for (int i = 0; i < 5; i++) mvc.perform(secure(post(i % 2 == 0 ? "/approvals/login" : "/mcp/login"), "198.51.100.7")
                .with(csrf()).param("username", "new-identifier-" + i).param("password", "wrong-password"))
                .andExpect(status().isFound());
        mvc.perform(secure(post("/mcp/login"), "198.51.100.7").with(csrf())
                .param("username", "another-new-identifier").param("password", "wrong-password"))
                .andExpect(status().isTooManyRequests());
    }

    @Test void untrustedForwardedHeadersDoNotCreateFreshLoginBudgets() throws Exception {
        for (int i = 0; i < 5; i++) mvc.perform(secure(post("/approvals/login"), "198.51.100.8")
                .header("X-Real-IP", "203.0.113." + i).with(csrf()).param("username", "identifier-" + i)
                .param("password", "wrong-password")).andExpect(status().isFound());
        mvc.perform(secure(post("/approvals/login"), "198.51.100.8").header("X-Real-IP", "203.0.113.99")
                .with(csrf()).param("username", "fresh").param("password", "wrong-password"))
                .andExpect(status().isTooManyRequests());
    }

    @Test void trustedIngressKeepsDistinctClientsSeparate() throws Exception {
        for (int i = 0; i < 5; i++) mvc.perform(secure(post("/approvals/login"), "192.0.2.9")
                .header("X-Real-IP", "203.0.113.1").with(csrf()).param("username", "identifier-" + i)
                .param("password", "wrong-password")).andExpect(status().isFound());
        mvc.perform(secure(post("/approvals/login"), "192.0.2.9").header("X-Real-IP", "203.0.113.2")
                .with(csrf()).param("username", "fresh").param("password", "wrong-password"))
                .andExpect(status().isFound());
        assertThat(windows.keySet()).anyMatch(key -> key.contains("203.0.113.1"))
                .anyMatch(key -> key.contains("203.0.113.2"));
    }

    @Test void consentAndConnectionWritesShareTheNativeActorBudgetAcrossIpsAndSessions() throws Exception {
        for (int i = 1; i <= 20; i++) mvc.perform(secure(post(switch (i % 3) {
            case 0 -> "/mcp/consent";
            case 1 -> "/mcp/connections/00000000-0000-0000-0000-000000000001/revoke";
            default -> "/approvals/mcp/00000000-0000-0000-0000-000000000001/approve";
        }), "198.51.100." + i)
                .session(session()).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(secure(post("/mcp/consent"), "198.51.100.21").session(session()).with(csrf()))
                .andExpect(status().isTooManyRequests());
        assertThat(pages.mutations).isEqualTo(20);
    }

    @Test void readingConsentAndConnectionsSharesAReadBudgetWithoutSpendingDecisionBudget() throws Exception {
        for (int i = 1; i <= 60; i++) mvc.perform(secure(get(switch (i % 3) {
            case 0 -> "/mcp/consent";
            case 1 -> "/mcp/connections";
            default -> "/approvals/mcp/00000000-0000-0000-0000-000000000001";
        }),
                "198.51.100." + i).session(session())).andExpect(status().isNoContent());
        mvc.perform(secure(get("/mcp/consent"), "198.51.100.61").session(session()))
                .andExpect(status().isTooManyRequests());
        mvc.perform(secure(post("/mcp/consent"), "198.51.100.62").session(session()).with(csrf()))
                .andExpect(status().isNoContent());
        assertThat(pages.mutations).isEqualTo(1);
    }

    @Test void missingCsrfStaysForbiddenEvenWhenRedisIsDownAndNeverReachesDecision() throws Exception {
        when(redis.execute(any(), anyList(), any(Object[].class)))
                .thenThrow(new RedisConnectionFailureException("private fixture"));
        mvc.perform(secure(post("/mcp/consent"), "198.51.100.7").session(session()))
                .andExpect(status().isForbidden());
        assertThat(pages.mutations).isZero();
    }

    @Test void redisOutageIsServiceUnavailableNotARedirectOrAnApprovedWrite() throws Exception {
        when(redis.execute(any(), anyList(), any(Object[].class)))
                .thenThrow(new RedisConnectionFailureException("private fixture"));
        mvc.perform(secure(post("/approvals/login"), "198.51.100.7").with(csrf())
                .param("username", "fresh").param("password", "wrong-password"))
                .andExpect(status().isServiceUnavailable());
        mvc.perform(secure(post("/mcp/consent"), "198.51.100.7").session(session()).with(csrf()))
                .andExpect(status().isServiceUnavailable());
        assertThat(pages.mutations).isZero();
    }

    @Test void headAndGetPagesShareTheNativeReadBudget() throws Exception {
        for (int i = 0; i < 59; i++) mvc.perform(secure(head("/mcp/connections"), "198.51.100.7").session(session()))
                .andExpect(status().isNoContent());
        mvc.perform(secure(get("/mcp/connections"), "198.51.100.7").session(session()))
                .andExpect(status().isNoContent());
        mvc.perform(secure(head("/mcp/connections"), "198.51.100.7").session(session()))
                .andExpect(status().isTooManyRequests());
        assertThat(pages.mutations).isZero();
    }

    @Test void expiredNativeSessionCannotReachConsentOrAllocateAnActorBudget() throws Exception {
        var session = session();
        session.setAttribute(HumanApprovalSessionPolicy.LOGIN_AT, Instant.now().minusSeconds(901));
        mvc.perform(secure(post("/mcp/consent"), "198.51.100.7").session(session).with(csrf()))
                .andExpect(status().isFound());
        assertThat(pages.mutations).isZero();
        assertThat(windows.keySet()).noneMatch(key -> key.contains("actor:"));
    }

    private MockHttpServletRequestBuilder secure(MockHttpServletRequestBuilder request, String ip) {
        return request.secure(true).with(value -> {
            value.setScheme("https"); value.setServerName("core.example.test"); value.setServerPort(443);
            value.setRemoteAddr(ip); return value;
        });
    }
    private MockHttpSession session() {
        var authorities = List.of(new SimpleGrantedAuthority(HumanApprovalAuthenticationProvider.AUTHORITY));
        // Required simple-name collision with the current domain account checked by the real session policy.
        var principal = new org.springframework.security.core.userdetails.User(actor.getId().toString(), "", authorities);
        var authentication = UsernamePasswordAuthenticationToken.authenticated(principal, null, authorities);
        authentication.setDetails("7");
        var security = SecurityContextHolder.createEmptyContext(); security.setAuthentication(authentication);
        var session = new MockHttpSession();
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, security);
        session.setAttribute(HumanApprovalSessionPolicy.LOGIN_AT, Instant.now());
        return session;
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc @EnableWebSecurity
    @Import(HumanApprovalSecurityConfiguration.class)
    static class Fixture {
        @Bean StringRedisTemplate redis() { return mock(StringRedisTemplate.class); }
        @Bean UserRepository users() { return mock(UserRepository.class); }
        @Bean AuthService accounts() { return mock(AuthService.class); }
        @Bean HumanApprovalAuthenticationProvider humanApprovalAuthenticationProvider(AuthService accounts) {
            return new HumanApprovalAuthenticationProvider(accounts);
        }
        @Bean HumanApprovalSessionPolicy policy(UserRepository users, ApplicationContext context) {
            return new HumanApprovalSessionPolicy(users,
                    new HumanApprovalProperties(true, URI.create("https://core.example.test"), Duration.ofMinutes(15)),
                    context.getBeanProvider(HumanApprovalSessionConstraint.class),
                    mock(AuthenticatedSessionOrigins.class), mock(MembershipSessionAccess.class));
        }
        @Bean HumanApprovalRateLimiter limiter(StringRedisTemplate redis) {
            return new HumanApprovalRateLimiter(redis, new TrustedClientIpResolver(new RateLimitProperties("192.0.2.0/24")));
        }
        @Bean McpOAuthProperties oauth() {
            return new McpOAuthProperties(URI.create("https://core.example.test"), URI.create("https://core.example.test/mcp"),
                    Path.of("unused-fixture-key"), "fixture", List.of(new McpOAuthProperties.Client("fixture", "Fixture",
                    Set.of(URI.create("https://client.example.test/callback")), Set.of("mcp.read"))), Duration.ofMinutes(15));
        }
        @Bean Pages pages() { return new Pages(); }
    }

    @RestController
    static class Pages {
        int mutations;
        @GetMapping({"/approvals/login", "/mcp/login", "/mcp/consent", "/mcp/connections", "/approvals/mcp/{id}"})
        ResponseEntity<Void> page() { return ResponseEntity.noContent().build(); }
        @PostMapping({"/mcp/consent", "/mcp/connections/{id}/revoke", "/approvals/mcp/{id}/approve", "/approvals/mcp/{id}/reject"})
        ResponseEntity<Void> decide() { mutations++; return ResponseEntity.noContent().build(); }
    }
}
