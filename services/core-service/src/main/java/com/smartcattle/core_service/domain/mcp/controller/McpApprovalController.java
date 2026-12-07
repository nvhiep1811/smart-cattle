package com.smartcattle.core_service.domain.mcp.controller;

import com.smartcattle.core_service.domain.business_tool.proposal.ProposalExpiredException;
import com.smartcattle.core_service.domain.mcp.service.McpApprovalService;
import com.smartcattle.core_service.domain.mcp.service.McpProposalService;
import com.smartcattle.core_service.integration.mcp.McpOAuthBoundaryFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URI;
import com.smartcattle.core_service.common.i18n.UiLocale;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;

/** Human browser endpoints only. Every authority/payload is loaded from the immutable original proposal. */
@Controller
@ConditionalOnProperty(name = "app.mcp.enabled", havingValue = "true")
public class McpApprovalController {
    private final McpProposalService proposals;
    private final McpApprovalService approvals;
    private final TemplateEngine pages;
    public McpApprovalController(McpProposalService proposals, McpApprovalService approvals,
                                 @Qualifier("mcpPageTemplates") TemplateEngine pages) {
        this.proposals = proposals; this.approvals = approvals; this.pages = pages;
    }
    @GetMapping("/approvals/mcp/{id}")
    public ResponseEntity<String> page(Authentication authentication, HttpServletRequest request,
            HttpServletResponse response, @PathVariable UUID id) {
        var locale = UiLocale.from(request);
        var context = new Context(locale);
        CsrfToken csrf = (CsrfToken) request.getAttribute(CsrfToken.class.getName()); csrf.getToken();
        context.setVariable("csrf", csrf); context.setVariable("base", request.getContextPath());
        context.setVariable("page", proposals.page(authentication, id, locale));
        String body = pages.process("approval", context);
        response.setHeader("Content-Security-Policy", McpOAuthBoundaryFilter.approvalContentPolicy());
        return html(200, body);
    }
    @PostMapping("/approvals/mcp/{id}/approve")
    public ResponseEntity<Void> approve(Authentication authentication, HttpServletRequest request, @PathVariable UUID id) {
        approvals.approve(authentication, id); return redirect(request, id);
    }
    @PostMapping("/approvals/mcp/{id}/reject")
    public ResponseEntity<Void> reject(Authentication authentication, HttpServletRequest request, @PathVariable UUID id) {
        proposals.reject(authentication, id); return redirect(request, id);
    }
    @ExceptionHandler(ProposalExpiredException.class)
    public ResponseEntity<String> expired(HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("Content-Security-Policy", McpOAuthBoundaryFilter.approvalContentPolicy());
        return html(410, pages.process("expired", new Context(UiLocale.from(request))));
    }
    private ResponseEntity<Void> redirect(HttpServletRequest request, UUID id) {
        return ResponseEntity.status(303).location(URI.create(request.getContextPath() + "/approvals/mcp/" + id))
                .header("Cache-Control", "no-store").build();
    }
    private ResponseEntity<String> html(int status, String body) {
        return ResponseEntity.status(status).contentType(MediaType.parseMediaType("text/html;charset=UTF-8"))
                .header("Cache-Control", "no-store").body(body);
    }
}
