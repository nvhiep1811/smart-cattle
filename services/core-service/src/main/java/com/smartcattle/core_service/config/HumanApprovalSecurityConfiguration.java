package com.smartcattle.core_service.config;

import com.smartcattle.core_service.domain.business_tool.service.HumanApprovalAuthenticationProvider;
import com.smartcattle.core_service.common.i18n.SpringMessageResolver;
import org.springframework.context.MessageSource;
import com.smartcattle.core_service.domain.business_tool.service.HumanApprovalSessionPolicy;
import com.smartcattle.core_service.integration.approval.HumanApprovalSessionFilter;
import com.smartcattle.core_service.integration.approval.HumanApprovalRateLimiter;
import com.smartcattle.core_service.integration.approval.HumanBrowserRequestThrottleFilter;
import com.smartcattle.core_service.integration.mcp.McpBrowserAuthenticationProvider;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.time.Instant;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.web.servlet.ServletContextInitializer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.savedrequest.HttpSessionRequestCache;
import org.springframework.web.filter.ForwardedHeaderFilter;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

/** One browser chain/cookie for native human login, independent of the conditional OAuth server. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnExpression("${app.mcp.enabled:false} || ${app.approvals.human.enabled:false}")
public class HumanApprovalSecurityConfiguration {
    @Bean @Order(1) SecurityFilterChain humanApprovalBrowserChain(HttpSecurity http,
            @Qualifier("humanApprovalAuthenticationProvider") HumanApprovalAuthenticationProvider authentication, ObjectProvider<McpBrowserAuthenticationProvider> legacy,
            HumanApprovalSessionPolicy policy, HumanApprovalRateLimiter limiter, ObjectProvider<ForwardedHeaderFilter> forwarding,
            @Value("${app.mcp.enabled:false}") boolean mcp) throws Exception {
        if (forwarding.stream().findAny().isPresent()) throw new IllegalArgumentException("Native human approval cannot run behind a ForwardedHeaderFilter");
        var cache = browserRequestCache(mcp);
        var provider = legacy.getIfAvailable();
        http.securityMatcher(request -> generic(path(request)) || mcp && legacy(path(request)))
                .authorizeHttpRequests(requests -> requests.requestMatchers("/approvals/login", "/mcp/login").permitAll()
                        .anyRequest().hasAnyAuthority(HumanApprovalAuthenticationProvider.AUTHORITY, "MCP_BROWSER"))
                .authenticationProvider(provider == null ? authentication : provider)
                // Avoid sendError dispatching to the stateless REST chain and replacing CSRF's 403 with 401.
                .exceptionHandling(errors -> errors.accessDeniedHandler((request, response, denied) -> response.setStatus(403)))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED).sessionFixation(fixation -> fixation.changeSessionId()))
                .requestCache(requests -> requests.requestCache(cache))
                .headers(headers -> headers.frameOptions(frame -> frame.deny()).contentSecurityPolicy(csp -> csp
                        .policyDirectives("default-src 'none'; style-src 'unsafe-inline'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'")))
                .formLogin(form -> form.loginPage("/approvals/login").loginProcessingUrl("/approvals/login")
                        .failureHandler((request, response, failure) -> response.sendRedirect(request.getContextPath()
                                + (path(request).equals("/mcp/login") ? "/mcp/login?error" : "/approvals/login?error")))
                        .successHandler((request, response, authenticated) -> {
                            var session = request.getSession(); session.setMaxInactiveInterval((int) policy.ttl().toSeconds());
                            session.setAttribute(HumanApprovalSessionPolicy.LOGIN_AT, Instant.now());
                            var saved = cache.getRequest(request, response); cache.removeRequest(request, response);
                            String target = request.getContextPath() + (path(request).equals("/mcp/login") ? "/mcp/login?authenticated" : "/approvals/login?authenticated");
                            if (saved != null) {
                                URI uri = URI.create(saved.getRedirectUrl());
                                String context = request.getContextPath();
                                if (mcp && uri.getRawPath().equals(context + "/oauth2/authorize")) target = uri.getRawPath() + "?" + uri.getRawQuery();
                                else if (uri.getRawPath().startsWith(context) && uri.getRawQuery() == null && safeApprovalPath(uri.getRawPath().substring(context.length()), mcp))
                                    target = uri.getRawPath();
                            }
                            response.sendRedirect(target);
                        }))
                .logout(logout -> logout.logoutRequestMatcher(request -> request.getMethod().equals("POST")
                                && (path(request).equals("/approvals/logout") || mcp && path(request).equals("/mcp/logout")))
                        .invalidateHttpSession(true).logoutSuccessHandler((request, response, authenticated) ->
                                response.sendRedirect(request.getContextPath() + (path(request).equals("/mcp/logout") ? "/mcp/login" : "/approvals/login"))))
                .addFilterBefore(new HumanBrowserRequestThrottleFilter(policy, limiter), UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(new HumanApprovalSessionFilter(policy), HumanBrowserRequestThrottleFilter.class);
        var chain = http.build();
        for (var filter : chain.getFilters()) if (filter instanceof UsernamePasswordAuthenticationFilter login)
            login.setRequiresAuthenticationRequestMatcher(request -> request.getMethod().equals("POST")
                    && (path(request).equals("/approvals/login") || mcp && path(request).equals("/mcp/login")));
        return chain;
    }
    @Bean("approvalPageTemplates") TemplateEngine approvalPageTemplates(MessageSource messages) {
        var resolver = new ClassLoaderTemplateResolver(); resolver.setPrefix("templates/approvals/"); resolver.setSuffix(".html");
        resolver.setCharacterEncoding("UTF-8"); resolver.setTemplateMode("HTML");
        var engine = new TemplateEngine(); engine.setTemplateResolver(resolver);
        engine.addMessageResolver(new SpringMessageResolver(messages)); return engine;
    }
    @Bean public ServletContextInitializer mcpSessionCookie() {
        return context -> {
            var cookie = context.getSessionCookieConfig();
            cookie.setName("SMARTCATTLE_MCP_SESSION"); cookie.setHttpOnly(true); cookie.setSecure(true); cookie.setAttribute("SameSite", "Lax");
        };
    }
    static HttpSessionRequestCache browserRequestCache(boolean mcp) {
        var cache = new HttpSessionRequestCache(); cache.setMatchingRequestParameterName(null);
        cache.setRequestMatcher(request -> request.getMethod().equals("GET") && (mcp && path(request).equals("/oauth2/authorize")
                || request.getQueryString() == null && safeApprovalPath(path(request), mcp)));
        return cache;
    }
    private static boolean safeApprovalPath(String path, boolean mcp) {
        return path.matches(HumanApprovalBoundaryFilter.LOCATOR) || mcp && path.matches(HumanApprovalBoundaryFilter.LOCATOR.replace("/delegated/", "/mcp/"));
    }
    private static boolean generic(String path) { return path.equals("/approvals/login") || path.equals("/approvals/logout") || path.startsWith("/approvals/delegated"); }
    private static boolean legacy(String path) {
        return Set.of("/mcp/login", "/mcp/logout", "/mcp/consent", "/mcp/connections").contains(path)
                || path.startsWith("/mcp/connections/") || path.startsWith("/approvals/mcp/");
    }
    private static String path(HttpServletRequest request) { return request.getRequestURI().substring(request.getContextPath().length()); }
}
