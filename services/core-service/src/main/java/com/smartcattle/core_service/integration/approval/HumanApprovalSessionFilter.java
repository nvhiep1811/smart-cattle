package com.smartcattle.core_service.integration.approval;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.service.HumanApprovalSessionPolicy;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.DateTimeException;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/** Security-chain filter only: not a servlet component, so REST/JWT never loads this browser session. */
@RequiredArgsConstructor
public class HumanApprovalSessionFilter extends OncePerRequestFilter {
    private final HumanApprovalSessionPolicy policy;
    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        response.setHeader("Cache-Control", "no-store"); response.setHeader("Referrer-Policy", "no-referrer");
        if (path.equals("/oauth2/authorize") && !request.getMethod().equals("GET")) { response.setStatus(403); return; }
        boolean human = path.startsWith("/mcp/") || path.startsWith("/approvals/") || path.equals("/oauth2/authorize");
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (human && authentication != null) {
            try {
                policy.require(authentication);
                var session = request.getSession(false);
                Instant now = Instant.now();
                if (session == null || !(session.getAttribute(HumanApprovalSessionPolicy.LOGIN_AT) instanceof Instant login)
                        || login.isAfter(now) || !login.plus(policy.ttl()).isAfter(now)) throw new AppException(ErrorCode.UNAUTHORIZED);
                if (session.getMaxInactiveInterval() <= 0 || session.getMaxInactiveInterval() > policy.ttl().toSeconds())
                    session.setMaxInactiveInterval((int) policy.ttl().toSeconds());
            } catch (AppException | DateTimeException invalid) {
                SecurityContextHolder.clearContext();
                var session = request.getSession(false); if (session != null) session.invalidate();
            }
        }
        chain.doFilter(request, response);
    }
}
