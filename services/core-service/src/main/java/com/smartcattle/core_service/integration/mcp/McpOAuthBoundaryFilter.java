package com.smartcattle.core_service.integration.mcp;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Locale;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UriUtils;

/** Before security/servlet form parsing: bounded OAuth input and canonical public host/origin. */
@Component @Order(Ordered.HIGHEST_PRECEDENCE + 19)
@ConditionalOnProperty(name = "app.mcp.enabled", havingValue = "true")
public class McpOAuthBoundaryFilter extends OncePerRequestFilter {
    private static final int MAXIMUM = 16384;
    private static final int MCP_MAXIMUM = 65536;
    private static final String CONTENT_POLICY = "default-src 'none'; base-uri 'none'; frame-ancestors 'none'; form-action 'self'";
    private static final String CONTENT_POLICY_END = "; object-src 'none'";
    // Authorize only the LF-normalized static <style> in templates/mcp/browser-style.html.
    public static final String BROWSER_STYLE_POLICY = "; style-src 'sha256-5CDsWroYZ3PVwCnA45UY7J8wzUJAQPNsqe5xavLDUIw='";
    // Browser pages embed the local PNG favicon; no network image source is permitted.
    public static final String BROWSER_IMAGE_POLICY = "; img-src data:";
    private final McpOAuthProperties properties;
    public McpOAuthBoundaryFilter(McpOAuthProperties properties) { this.properties = properties; }
    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String raw = request.getRequestURI().substring(request.getContextPath().length());
        String path;
        try { path = UriUtils.decode(raw, StandardCharsets.UTF_8); } catch (IllegalArgumentException malformed) { response.setStatus(400); return; }
        boolean protectedRoute = path.equals("/mcp") || path.startsWith("/oauth2/") || path.equals("/mcp/login") || path.equals("/mcp/consent")
                || path.equals("/mcp/logout") || path.equals("/mcp/connections") || path.startsWith("/mcp/connections/")
                || path.startsWith("/approvals/mcp/") || path.startsWith("/.well-known/");
        if (!protectedRoute) { chain.doFilter(request, response); return; }
        boolean human = path.startsWith("/mcp/") || path.startsWith("/approvals/");
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("Referrer-Policy", human ? "same-origin" : "no-referrer");
        response.setHeader("Content-Security-Policy", CONTENT_POLICY + CONTENT_POLICY_END);
        int publicPort = properties.issuer().getPort() < 0 ? 443 : properties.issuer().getPort();
        if (!raw.equals(path) || !properties.issuer().getHost().equalsIgnoreCase(request.getServerName())
                || !request.isSecure() || request.getServerPort() != publicPort) { response.setStatus(400); return; }
        if (request.getQueryString() != null && request.getQueryString().length() > 8192) { response.setStatus(414); return; }
        String origin = request.getHeader("Origin");
        if (human && !"GET".equals(request.getMethod()) && ("cross-site".equals(request.getHeader("Sec-Fetch-Site"))
                || origin != null && !origin.equals(origin(properties.issuer())))) { response.setStatus(403); return; }
        int limit = path.equals("/mcp") ? MCP_MAXIMUM : MAXIMUM;
        if (path.equals("/mcp") && ("GET".equals(request.getMethod()) || "DELETE".equals(request.getMethod()))
                && (request.getContentLengthLong() > 0 || request.getHeader("Transfer-Encoding") != null
                    || request.getInputStream().read() != -1)) { response.setStatus(400); return; }
        if (request.getContentLengthLong() > limit) { response.setStatus(413); return; }
        if ("POST".equals(request.getMethod())) {
            byte[] content = request.getInputStream().readNBytes(limit + 1);
            if (content.length > limit) { response.setStatus(413); return; }
            if (path.equals("/mcp")) {
                String contentType = request.getContentType();
                if (contentType == null || !contentType.split(";", 2)[0].trim().equalsIgnoreCase("application/json")) {
                    response.setStatus(415); return;
                }
                chain.doFilter(new BoundedRequest(request, content), response); return;
            }
            FormRequest bounded;
            try { bounded = new FormRequest(request, content); }
            catch (IllegalArgumentException malformed) {
                response.setStatus(400);
                if (path.equals("/oauth2/token")) {
                    response.setContentType("application/json");
                    response.getWriter().write("{\"error\":\"invalid_request\"}");
                }
                return;
            }
            chain.doFilter(bounded, response);
        } else chain.doFilter(request, response);
    }
    public static String approvalContentPolicy() {
        return CONTENT_POLICY + CONTENT_POLICY_END + BROWSER_STYLE_POLICY + BROWSER_IMAGE_POLICY;
    }

    /** Browser form redirects may only go to the origin of an already validated, pending OAuth callback. */
    public static String consentContentPolicy(URI registeredRedirect) {
        int port = registeredRedirect.getPort();
        return CONTENT_POLICY + " " + registeredRedirect.getScheme() + "://" + registeredRedirect.getHost()
                + (port < 0 ? "" : ":" + port) + CONTENT_POLICY_END;
    }
    private String origin(URI uri) { return uri.getScheme() + "://" + uri.getRawAuthority(); }
    private static class BoundedRequest extends HttpServletRequestWrapper {
        private final byte[] content;
        BoundedRequest(HttpServletRequest original, byte[] content) { super(original); this.content = content; }
        @Override public BufferedReader getReader() { return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8)); }
        @Override public ServletInputStream getInputStream() {
            var source = new ByteArrayInputStream(content);
            return new ServletInputStream() {
                @Override public int read() { return source.read(); }
                @Override public boolean isFinished() { return source.available() == 0; }
                @Override public boolean isReady() { return true; }
                @Override public void setReadListener(ReadListener listener) { throw new UnsupportedOperationException("Bounded synchronous request"); }
            };
        }
    }
    private static class FormRequest extends BoundedRequest {
        private final Map<String, String[]> parameters;
        FormRequest(HttpServletRequest original, byte[] content) {
            super(original, content);
            // Never combine a servlet's already-parsed form with the same raw body a second time.
            var values = new LinkedHashMap<String, String[]>();
            if (content.length > 0) {
                if (original.getContentType() == null || !original.getContentType().toLowerCase(Locale.ROOT)
                        .startsWith("application/x-www-form-urlencoded")) throw new IllegalArgumentException();
                if (original.getQueryString() != null && !original.getQueryString().isEmpty()) parse(original.getQueryString(), values);
                parse(new String(content, StandardCharsets.UTF_8), values);
            } else values.putAll(original.getParameterMap());
            if (values.size() > 40 || values.values().stream().anyMatch(value -> value.length != 1)) throw new IllegalArgumentException();
            this.parameters = Collections.unmodifiableMap(values);
        }
        private static void parse(String form, Map<String, String[]> values) {
            for (String pair : form.split("&", -1)) {
                int equals = pair.indexOf('='); if (equals < 1) throw new IllegalArgumentException();
                String key = URLDecoder.decode(pair.substring(0, equals), StandardCharsets.UTF_8);
                String value = URLDecoder.decode(pair.substring(equals + 1), StandardCharsets.UTF_8);
                if (values.putIfAbsent(key, new String[]{value}) != null || values.size() > 40) throw new IllegalArgumentException();
            }
        }
        @Override public String getParameter(String name) { String[] values = parameters.get(name); return values == null ? null : values[0]; }
        @Override public String[] getParameterValues(String name) { var values = parameters.get(name); return values == null ? null : values.clone(); }
        @Override public Enumeration<String> getParameterNames() { return Collections.enumeration(parameters.keySet()); }
        @Override public Map<String, String[]> getParameterMap() { return parameters; }
    }
}
