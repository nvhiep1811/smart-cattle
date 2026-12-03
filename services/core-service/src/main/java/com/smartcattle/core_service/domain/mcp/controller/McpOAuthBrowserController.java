package com.smartcattle.core_service.domain.mcp.controller;

import com.smartcattle.core_service.domain.mcp.service.McpOAuthConsentService;
import com.smartcattle.core_service.domain.mcp.service.McpConnectionService;
import com.smartcattle.core_service.domain.business_tool.service.HumanApprovalAuthenticationProvider;
import com.smartcattle.core_service.integration.mcp.McpOAuthBoundaryFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.PathVariable;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;
import java.net.URI;
import com.smartcattle.core_service.common.i18n.UiLocale;
import java.util.UUID;

/** HTML human interaction only, not an MCP tool or JSON domain API. */
@Controller
@ConditionalOnProperty(name = "app.mcp.enabled", havingValue = "true")
public class McpOAuthBrowserController {
    private final McpOAuthConsentService consents;
    private final TemplateEngine pages;
    private final McpConnectionService connections;
    public McpOAuthBrowserController(McpOAuthConsentService consents, McpConnectionService connections,
                                     @Qualifier("mcpPageTemplates") TemplateEngine pages) {
        this.consents = consents; this.connections = connections; this.pages = pages;
    }
    @GetMapping("/mcp/login") public ResponseEntity<String> login(Authentication authentication, HttpServletRequest request,
            HttpServletResponse response) {
        var context = context(request); context.setVariable("failed", request.getParameter("error") != null);
        context.setVariable("authenticated", authentication != null && authentication.isAuthenticated()
                && authentication.getAuthorities().stream().anyMatch(authority -> "MCP_BROWSER".equals(authority.getAuthority())
                    || HumanApprovalAuthenticationProvider.AUTHORITY.equals(authority.getAuthority())));
        return html("login", context, response);
    }
    @GetMapping("/mcp/consent") public ResponseEntity<String> consent(Authentication authentication, HttpServletRequest request,
            HttpServletResponse response,
            @RequestParam String client_id, @RequestParam String state) {
        var consent = consents.page(authentication, client_id, state);
        var context = context(request); context.setVariable("consent", consent);
        // Replace the boundary default; two CSP headers would intersect and still block the callback.
        response.setHeader("Content-Security-Policy", McpOAuthBoundaryFilter.consentContentPolicy(consent.registeredRedirect()));
        return html("consent", context, response);
    }
    @PostMapping("/mcp/consent") public ResponseEntity<?> decide(Authentication authentication,
            HttpServletRequest request, HttpServletResponse response,
            @RequestParam String client_id, @RequestParam String state,
            @RequestParam(required = false) UUID farmId, @RequestParam String decision) {
        if (!"approve".equals(decision) && !"reject".equals(decision)) return ResponseEntity.badRequest().build();
        URI target = URI.create(consents.decide(authentication, client_id, state, farmId, "approve".equals(decision)));
        if ("https".equalsIgnoreCase(target.getScheme())
                && "oauth-redirect.googleusercontent.com".equalsIgnoreCase(target.getHost())
                && (target.getPort() == -1 || target.getPort() == 443)
                && target.getRawPath().startsWith("/r/user_bound_custom-mcp-")) {
            // End the form's redirect chain before Google's relay starts a new navigation.
            // The destination comes from the validated OAuth decision, never from a form parameter.
            response.setHeader("Referrer-Policy", "no-referrer");
            var context = new Context(UiLocale.from(request));
            context.setVariable("callback", target.toASCIIString());
            return html("gemini-handoff", context, response);
        }
        return ResponseEntity.status(303).location(target).header(HttpHeaders.CACHE_CONTROL, "no-store").build();
    }
    @GetMapping("/mcp/connections") public ResponseEntity<String> connections(Authentication authentication, HttpServletRequest request,
            HttpServletResponse response) {
        var context = context(request);
        var listing = connections.list(authentication);
        context.setVariable("connections", listing.connections());
        context.setVariable("asOf", listing.asOf());
        return html("connections", context, response);
    }
    @PostMapping("/mcp/connections/{id}/revoke") public ResponseEntity<Void> revoke(Authentication authentication,
            HttpServletRequest request, @PathVariable UUID id) {
        connections.revoke(authentication, id);
        return ResponseEntity.status(303).location(URI.create(request.getContextPath() + "/mcp/connections"))
                .header(HttpHeaders.CACHE_CONTROL, "no-store").build();
    }
    private Context context(HttpServletRequest request) {
        var context = new Context(UiLocale.from(request));
        CsrfToken csrf = (CsrfToken) request.getAttribute(CsrfToken.class.getName()); csrf.getToken(); // Resolve the deferred token before rendering.
        context.setVariable("csrf", csrf); context.setVariable("base", request.getContextPath()); return context;
    }
    private ResponseEntity<String> html(String template, Context context, HttpServletResponse response) {
        String body = pages.process(template, context);
        // Keep the single route-specific policy and allow only the fixed style hash and embedded images.
        String policy = response.getHeader("Content-Security-Policy");
        if (policy != null) {
            response.setHeader("Content-Security-Policy",
                    policy + McpOAuthBoundaryFilter.BROWSER_STYLE_POLICY + McpOAuthBoundaryFilter.BROWSER_IMAGE_POLICY);
        }
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/html;charset=UTF-8"))
                .header(HttpHeaders.CACHE_CONTROL, "no-store").body(body);
    }
}
