package com.smartcattle.core_service.integration.approval;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.service.HumanApprovalSessionPolicy;
import com.smartcattle.core_service.integration.approval.HumanApprovalRateLimiter.Operation;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/** Browser-chain only, after CSRF and native-session validation, before form authentication.
 * Delegated pages already invoke the shared limiter in their controller; do not count twice.
 */
@RequiredArgsConstructor
public class HumanBrowserRequestThrottleFilter extends OncePerRequestFilter {
    private final HumanApprovalSessionPolicy sessions;
    private final HumanApprovalRateLimiter limiter;

    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        boolean post = request.getMethod().equals("POST");
        boolean read = request.getMethod().equals("GET") || request.getMethod().equals("HEAD");
        boolean login = path.equals("/approvals/login") || path.equals("/mcp/login");
        boolean mcpPage = path.equals("/mcp/consent") || path.equals("/mcp/connections")
                || path.startsWith("/mcp/connections/") || path.startsWith("/approvals/mcp/");
        try {
            if (post && login) {
                limiter.checkLogin(request);
            } else if (mcpPage && (post || read)) {
                var authentication = SecurityContextHolder.getContext().getAuthentication();
                // Unauthenticated/expired sessions must still use the chain's normal login redirect.
                if (authentication != null && authentication.isAuthenticated())
                    limiter.check(sessions.require(authentication).getId(), request, post ? Operation.DECISION : Operation.READ);
            }
        } catch (AppException denied) {
            ErrorCode code = denied.getErrorCode();
            response.setHeader("Cache-Control", "no-store");
            if (code == ErrorCode.TOO_MANY_REQUESTS) response.setHeader("Retry-After", "60");
            response.setStatus(code == ErrorCode.TOO_MANY_REQUESTS ? 429
                    : code == ErrorCode.SERVICE_UNAVAILABLE ? 503 : 401);
            return;
        }
        chain.doFilter(request, response);
    }
}
