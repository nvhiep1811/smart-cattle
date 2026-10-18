package com.smartcattle.core_service.domain.business_tool.controller;

import com.smartcattle.core_service.config.properties.DelegatedProposalProperties;
import com.smartcattle.core_service.domain.agent.AgentActionProposalExpiredException;
import com.smartcattle.core_service.domain.business_tool.service.DelegatedApprovalFacade;
import com.smartcattle.core_service.domain.business_tool.service.DelegatedApprovalService;
import com.smartcattle.core_service.domain.business_tool.service.HumanApprovalSessionPolicy;
import com.smartcattle.core_service.integration.approval.HumanApprovalRateLimiter;
import com.smartcattle.core_service.integration.approval.HumanApprovalRateLimiter.Operation;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.Locale;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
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

/** A locator does not grant authority; only the native human session can approve or reject. */
@Controller
@ConditionalOnExpression("${app.mcp.enabled:false} || ${app.approvals.human.enabled:false}")
public class DelegatedApprovalController {
    private final DelegatedApprovalService workflow;
    private final DelegatedApprovalFacade approvals;
    private final DelegatedProposalProperties properties;
    private final TemplateEngine pages;
    private final HumanApprovalSessionPolicy browser;
    private final HumanApprovalRateLimiter limiter;
    public DelegatedApprovalController(DelegatedApprovalService workflow, DelegatedApprovalFacade approvals,
            DelegatedProposalProperties properties, @Qualifier("approvalPageTemplates") TemplateEngine pages,
            HumanApprovalSessionPolicy browser, HumanApprovalRateLimiter limiter) {
        this.workflow = workflow; this.approvals = approvals; this.properties = properties; this.pages = pages;
        this.browser = browser; this.limiter = limiter;
    }
    @GetMapping("/approvals/delegated/{id}")
    public ResponseEntity<String> page(Authentication authentication, HttpServletRequest request, @PathVariable UUID id) {
        limiter.check(browser.require(authentication).getId(), request, Operation.READ);
        var page = workflow.page(authentication, id);
        var context = new Context(Locale.forLanguageTag("vi"));
        CsrfToken csrf = (CsrfToken) request.getAttribute(CsrfToken.class.getName()); csrf.getToken();
        context.setVariable("csrf", csrf); context.setVariable("base", request.getContextPath()); context.setVariable("page", page);
        boolean live = properties.decisionsEnabled() && !page.executionStatus().equals("EXPIRED")
                && (page.confirmationStatus().equals("PENDING") || page.confirmationStatus().equals("CONFIRMED_PENDING_EXECUTION")
                    && page.executionStatus().equals("NOT_EXECUTED"));
        context.setVariable("canApprove", live); context.setVariable("canReject", live && page.confirmationStatus().equals("PENDING"));
        return html(200, pages.process("delegated", context));
    }
    @PostMapping("/approvals/delegated/{id}/approve")
    public ResponseEntity<Void> approve(Authentication authentication, HttpServletRequest request, @PathVariable UUID id) {
        limiter.check(browser.require(authentication).getId(), request, Operation.DECISION);
        approvals.approve(authentication, id); return redirect(request, id);
    }
    @PostMapping("/approvals/delegated/{id}/reject")
    public ResponseEntity<Void> reject(Authentication authentication, HttpServletRequest request, @PathVariable UUID id) {
        limiter.check(browser.require(authentication).getId(), request, Operation.DECISION);
        workflow.reject(authentication, id); return redirect(request, id);
    }
    @ExceptionHandler(AgentActionProposalExpiredException.class)
    public ResponseEntity<String> expired() {
        return html(410, "<!doctype html><html lang=\"vi\"><head><meta charset=\"UTF-8\"><title>Đề xuất đã hết hạn</title></head><body><main><h1>Đề xuất đã hết hạn</h1><p>Hãy tạo đề xuất mới nếu vẫn cần thao tác này.</p></main></body></html>");
    }
    private ResponseEntity<Void> redirect(HttpServletRequest request, UUID id) {
        return ResponseEntity.status(303).location(URI.create(request.getContextPath() + "/approvals/delegated/" + id)).header("Cache-Control", "no-store").build();
    }
    private ResponseEntity<String> html(int status, String body) {
        return ResponseEntity.status(status).contentType(MediaType.parseMediaType("text/html;charset=UTF-8"))
                .header("Cache-Control", "no-store").header("Referrer-Policy", "no-referrer").body(body);
    }
}
