package com.smartcattle.core_service.domain.mcp.controller;

import com.smartcattle.core_service.domain.agent.AgentActionProposalExpiredException;
import com.smartcattle.core_service.domain.mcp.service.McpApprovalService;
import com.smartcattle.core_service.domain.mcp.service.McpProposalService;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.Locale;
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
    public ResponseEntity<String> page(Authentication authentication, HttpServletRequest request, @PathVariable UUID id) {
        var context = new Context(Locale.forLanguageTag("vi"));
        CsrfToken csrf = (CsrfToken) request.getAttribute(CsrfToken.class.getName()); csrf.getToken();
        context.setVariable("csrf", csrf); context.setVariable("base", request.getContextPath());
        context.setVariable("page", proposals.page(authentication, id));
        return html(200, pages.process("approval", context));
    }
    @PostMapping("/approvals/mcp/{id}/approve")
    public ResponseEntity<Void> approve(Authentication authentication, HttpServletRequest request, @PathVariable UUID id) {
        approvals.approve(authentication, id); return redirect(request, id);
    }
    @PostMapping("/approvals/mcp/{id}/reject")
    public ResponseEntity<Void> reject(Authentication authentication, HttpServletRequest request, @PathVariable UUID id) {
        proposals.reject(authentication, id); return redirect(request, id);
    }
    @ExceptionHandler(AgentActionProposalExpiredException.class)
    public ResponseEntity<String> expired() {
        return html(410, "<!doctype html><html lang=\"vi\"><head><meta charset=\"UTF-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>Đề xuất đã hết hạn</title></head><body><main><h1>Đề xuất đã hết hạn</h1><p>Không có dữ liệu nghiệp vụ được tạo. Hãy tạo đề xuất mới nếu vẫn cần thao tác này.</p></main></body></html>");
    }
    private ResponseEntity<Void> redirect(HttpServletRequest request, UUID id) {
        return ResponseEntity.status(303).location(URI.create(request.getContextPath() + "/approvals/mcp/" + id))
                .header("Cache-Control", "no-store").build();
    }
    private ResponseEntity<String> html(int status, String body) {
        return ResponseEntity.status(status).contentType(MediaType.parseMediaType("text/html;charset=UTF-8"))
                .header("Cache-Control", "no-store").header("Referrer-Policy", "no-referrer").body(body);
    }
}
