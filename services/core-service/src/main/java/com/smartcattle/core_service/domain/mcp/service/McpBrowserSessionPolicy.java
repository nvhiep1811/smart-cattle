package com.smartcattle.core_service.domain.mcp.service;

import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.business_tool.service.HumanApprovalSessionPolicy;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

@Service @RequiredArgsConstructor
@ConditionalOnProperty(name = "app.mcp.enabled", havingValue = "true")
public class McpBrowserSessionPolicy {
    private final HumanApprovalSessionPolicy browser;
    public User require(Authentication authentication) {
        return browser.require(authentication);
    }
}
