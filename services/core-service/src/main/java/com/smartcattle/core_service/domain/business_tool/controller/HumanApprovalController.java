package com.smartcattle.core_service.domain.business_tool.controller;

import com.smartcattle.core_service.domain.business_tool.service.HumanApprovalAuthenticationProvider;
import jakarta.servlet.http.HttpServletRequest;
import com.smartcattle.core_service.common.i18n.UiLocale;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;

@Controller
@ConditionalOnExpression("${app.mcp.enabled:false} || ${app.approvals.human.enabled:false}")
public class HumanApprovalController {
    private final TemplateEngine pages;
    public HumanApprovalController(@Qualifier("approvalPageTemplates") TemplateEngine pages) { this.pages = pages; }
    @GetMapping("/approvals/login") public ResponseEntity<String> login(Authentication authentication, HttpServletRequest request) {
        var context = new Context(UiLocale.from(request));
        CsrfToken csrf = (CsrfToken) request.getAttribute(CsrfToken.class.getName()); csrf.getToken();
        context.setVariable("csrf", csrf); context.setVariable("base", request.getContextPath());
        context.setVariable("failed", request.getParameter("error") != null);
        context.setVariable("authenticated", authentication != null && authentication.isAuthenticated()
                && authentication.getAuthorities().stream().anyMatch(authority -> HumanApprovalAuthenticationProvider.AUTHORITY.equals(authority.getAuthority())
                    || "MCP_BROWSER".equals(authority.getAuthority())));
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/html;charset=UTF-8"))
                .header("Cache-Control", "no-store").header("Referrer-Policy", "no-referrer").body(pages.process("login", context));
    }
}
