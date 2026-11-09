package com.smartcattle.core_service.config;

import com.smartcattle.core_service.domain.business_tool.controller.HumanApprovalController;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.DefaultCsrfToken;
import org.thymeleaf.context.Context;
import java.util.Locale;
import java.util.Map;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ApprovalPageLocalizationTest {
    @Test void consentUsesEnglishOrVietnameseAndEscapesUntrustedClientNames() {
        var messages = new ResourceBundleMessageSource();
        messages.setBasename("messages"); messages.setDefaultEncoding("UTF-8"); messages.setFallbackToSystemLocale(false);
        var engine = new McpOAuthConfiguration().mcpPageTemplates(messages);
        for (Locale locale : List.of(Locale.ENGLISH, Locale.forLanguageTag("vi"))) {
            var context = new Context(locale);
            context.setVariable("base", "/api/v1");
            context.setVariable("csrf", new DefaultCsrfToken("X-CSRF-TOKEN", "_csrf", "fixture-token"));
            context.setVariable("consent", Map.of("clientName", "<script>alert(1)</script>", "clientId", "fixture-client",
                    "state", "fixture-state", "scopes", List.of("mcp.read", "mcp.propose"),
                    "farms", List.of(Map.of("id", "fixture-farm", "name", "Farm"))));
            String html = engine.process("consent", context);
            assertThat(html).contains("lang=\"" + locale.getLanguage() + "\"", "fixture-state", "fixture-token", "&lt;script&gt;")
                    .doesNotContain("<script>", "??mcp.");
            assertThat(html).contains(locale.equals(Locale.ENGLISH) ? "Grant connection access" : "Cấp quyền kết nối");
        }
    }

    @Test void englishLoginRendersTranslatedCopyAndPreservesCsrfAndEscaping() {
        var messages = new ResourceBundleMessageSource();
        messages.setBasename("messages"); messages.setDefaultEncoding("UTF-8"); messages.setFallbackToSystemLocale(false);
        var engine = new HumanApprovalSecurityConfiguration().approvalPageTemplates(messages);
        var request = new MockHttpServletRequest();
        request.addHeader("Accept-Language", "en-US");
        request.setContextPath("/api/v1");
        request.setAttribute(CsrfToken.class.getName(), new DefaultCsrfToken("X-CSRF-TOKEN", "_csrf", "fixture-token"));
        var response = new HumanApprovalController(engine).login(null, request);
        assertThat(response.getBody()).contains("lang=\"en\"", "Review a request", "fixture-token", "/api/v1/approvals/login")
                .doesNotContain("Đăng nhập bằng tài khoản");
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
    }
}
