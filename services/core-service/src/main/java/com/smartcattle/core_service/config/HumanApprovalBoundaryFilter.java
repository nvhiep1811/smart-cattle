package com.smartcattle.core_service.config;

import com.smartcattle.core_service.domain.business_tool.service.HumanApprovalSessionPolicy;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UriUtils;

/** Before security/form parsing. These are human form routes, not JWT/MCP JSON endpoints. */
@Component @Order(Ordered.HIGHEST_PRECEDENCE + 18)
@ConditionalOnExpression("${app.mcp.enabled:false} || ${app.approvals.human.enabled:false}")
public class HumanApprovalBoundaryFilter extends OncePerRequestFilter {
    public static final String LOCATOR = "/approvals/delegated/[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}";
    private static final int LIMIT = 8192;
    private final URI origin;
    public HumanApprovalBoundaryFilter(HumanApprovalSessionPolicy policy) { origin = policy.origin(); }
    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String raw = request.getRequestURI().substring(request.getContextPath().length()), path;
        try { path = UriUtils.decode(raw, StandardCharsets.UTF_8); }
        catch (IllegalArgumentException malformed) { response.setStatus(400); return; }
        if (!(path.equals("/approvals/login") || path.equals("/approvals/logout") || path.startsWith("/approvals/delegated"))) {
            chain.doFilter(request, response); return;
        }
        response.setHeader("Cache-Control", "no-store"); response.setHeader("Referrer-Policy", "no-referrer");
        response.setHeader("X-Frame-Options", "DENY");
        response.setHeader("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'");
        if (!raw.equals(path) || !request.isSecure() || !request.getScheme().equals("https")
                || !origin.getHost().equalsIgnoreCase(request.getServerName())
                || request.getServerPort() != (origin.getPort() < 0 ? 443 : origin.getPort())) { response.setStatus(400); return; }
        boolean login = path.equals("/approvals/login"), logout = path.equals("/approvals/logout");
        boolean locator = path.matches(LOCATOR), decision = path.matches(LOCATOR + "/(?:approve|reject)");
        if (!(login || logout || locator || decision)) { response.setStatus(404); return; }
        boolean get = request.getMethod().equals("GET"), post = request.getMethod().equals("POST");
        if (!(login && (get || post) || logout && post || locator && get || decision && post)) { response.setStatus(405); return; }
        String query = request.getQueryString();
        if (query != null && query.length() > LIMIT) { response.setStatus(414); return; }
        if (query != null && !(get && login && Set.of("error", "authenticated").contains(query))) { response.setStatus(400); return; }
        if (post && ("cross-site".equals(request.getHeader("Sec-Fetch-Site")) || !validOriginHeaders(request))) { response.setStatus(403); return; }
        if (request.getContentLengthLong() > LIMIT) { response.setStatus(413); return; }
        if (!post) { chain.doFilter(request, response); return; }
        byte[] content = request.getInputStream().readNBytes(LIMIT + 1);
        if (content.length > LIMIT) { response.setStatus(413); return; }
        if (content.length > 0 && (request.getContentType() == null
                || !request.getContentType().split(";", 2)[0].trim().equalsIgnoreCase("application/x-www-form-urlencoded"))) {
            response.setStatus(415); return;
        }
        Form form;
        try { form = new Form(request, content, login); }
        catch (IllegalArgumentException malformed) { response.setStatus(400); return; }
        chain.doFilter(form, response);
    }
    private boolean validOriginHeaders(HttpServletRequest request) {
        var values = Collections.list(request.getHeaders("Origin"));
        if (values.isEmpty()) return true; // Non-browser clients still need native session + CSRF.
        if (values.size() != 1) return false;
        try {
            URI supplied = URI.create(values.getFirst());
            return supplied.getHost() != null && supplied.getUserInfo() == null && supplied.getRawQuery() == null && supplied.getFragment() == null
                    && supplied.getRawPath().isEmpty() && !supplied.toString().contains("%") && HumanApprovalSessionPolicy.sameOrigin(origin, supplied);
        } catch (IllegalArgumentException malformed) { return false; }
    }
    private static final class Form extends HttpServletRequestWrapper {
        private final byte[] content;
        private final Map<String, String[]> fields;
        Form(HttpServletRequest original, byte[] content, boolean login) {
            super(original); this.content = content;
            Set<String> allowed = login ? Set.of("username", "password", "_csrf") : Set.of("_csrf");
            var fields = new LinkedHashMap<String, String[]>();
            if (content.length == 0) fields.putAll(original.getParameterMap());
            else for (String pair : new String(content, StandardCharsets.UTF_8).split("&", -1)) {
                int equal = pair.indexOf('='); if (equal < 1) throw new IllegalArgumentException();
                String name = URLDecoder.decode(pair.substring(0, equal), StandardCharsets.UTF_8);
                String value = URLDecoder.decode(pair.substring(equal + 1), StandardCharsets.UTF_8);
                if (fields.putIfAbsent(name, new String[]{value}) != null) throw new IllegalArgumentException();
            }
            if (!allowed.containsAll(fields.keySet()) || fields.values().stream().anyMatch(value -> value == null || value.length != 1)
                    || fields.values().stream().mapToInt(value -> value[0].getBytes(StandardCharsets.UTF_8).length).sum() > LIMIT)
                throw new IllegalArgumentException();
            this.fields = Collections.unmodifiableMap(fields);
        }
        @Override public String getParameter(String name) { var value = fields.get(name); return value == null ? null : value[0]; }
        @Override public String[] getParameterValues(String name) { var value = fields.get(name); return value == null ? null : value.clone(); }
        @Override public Map<String, String[]> getParameterMap() { return fields; }
        @Override public Enumeration<String> getParameterNames() { return Collections.enumeration(fields.keySet()); }
        @Override public ServletInputStream getInputStream() {
            var input = new ByteArrayInputStream(content);
            return new ServletInputStream() {
                @Override public int read() { return input.read(); }
                @Override public boolean isFinished() { return input.available() == 0; }
                @Override public boolean isReady() { return true; }
                @Override public void setReadListener(ReadListener listener) { throw new UnsupportedOperationException("Bounded synchronous form"); }
            };
        }
    }
}
