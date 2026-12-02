package com.smartcattle.core_service.config;

import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads.TargetResource;
import com.smartcattle.core_service.domain.business_tool.controller.HumanApprovalController;
import com.smartcattle.core_service.domain.business_tool.proposal.ProposalExpiredException;
import com.smartcattle.core_service.domain.mcp.controller.McpApprovalController;
import com.smartcattle.core_service.domain.mcp.controller.McpOAuthBrowserController;
import com.smartcattle.core_service.domain.mcp.dto.McpProposalDtos;
import com.smartcattle.core_service.domain.mcp.service.McpApprovalService;
import com.smartcattle.core_service.domain.mcp.service.McpConnectionService;
import com.smartcattle.core_service.domain.mcp.service.McpOAuthConsentService;
import com.smartcattle.core_service.domain.mcp.service.McpProposalService;
import com.smartcattle.core_service.integration.mcp.McpOAuthBoundaryFilter;
import com.smartcattle.core_service.integration.mcp.McpOAuthProperties;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.DefaultCsrfToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class McpBrowserPresentationTest {
    private static final Pattern STYLE = Pattern.compile("<style>(.*?)</style>", Pattern.DOTALL);
    private final MockMvc mvc = mvc();

    @ParameterizedTest
    @CsvSource({
            "login,/mcp/login,form-action 'self',Đăng nhập SmartCattle",
            "consent,/mcp/consent,form-action 'self' https://client.example.test,Cấp quyền kết nối",
            "connections,/mcp/logout,form-action 'self',Kết nối AI của bạn"
    })
    void mcpPagesAllowOnlyTheirRenderedStylesheet(String page, String action, String formPolicy, String heading) throws Exception {
        var response = mvc.perform(get("/mcp/" + page).secure(true)
                        .queryParam("client_id", "fixture-client").queryParam("state", "fixture-state")
                        .header("Accept-Language", "vi")
                        .requestAttr(CsrfToken.class.getName(), new DefaultCsrfToken("X-CSRF-TOKEN", "_csrf", "fixture-csrf"))
                        .with(request -> {
                            request.setServerName("issuer.example.test");
                            request.setServerPort(443);
                            return request;
                        }))
                .andExpect(status().isOk())
                .andExpect(content().contentType("text/html;charset=UTF-8"))
                .andReturn().getResponse();

        String html = response.getContentAsString(StandardCharsets.UTF_8);
        var style = STYLE.matcher(html);
        assertThat(style.find()).as("a stylesheet is rendered for the MCP browser page").isTrue();
        String css = style.group(1).replace("\r\n", "\n").replace('\r', '\n');
        String hash = Base64.getEncoder().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(css.getBytes(StandardCharsets.UTF_8)));
        assertThat(style.find()).isFalse();
        assertThat(response.getHeaders("Content-Security-Policy")).singleElement().satisfies(policy ->
                assertThat(policy.split(";\\s*")).containsExactlyInAnyOrder("default-src 'none'", "base-uri 'none'",
                        "frame-ancestors 'none'", formPolicy, "object-src 'none'", "style-src 'sha256-" + hash + "'"));
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(html).contains("<h1>" + heading + "</h1>", "action=\"" + action + "\"",
                "name=\"_csrf\" value=\"fixture-csrf\"").doesNotContain("<script");
    }

    private MockMvc mvc() {
        var messages = new ResourceBundleMessageSource();
        messages.setBasename("messages");
        messages.setDefaultEncoding(StandardCharsets.UTF_8.name());
        var properties = mock(McpOAuthProperties.class);
        when(properties.issuer()).thenReturn(URI.create("https://issuer.example.test/api/v1"));
        var consents = mock(McpOAuthConsentService.class);
        when(consents.page(null, "fixture-client", "fixture-state")).thenReturn(
                new McpOAuthConsentService.Page("fixture-client", "Fixture AI", "fixture-state", List.of("mcp.read"),
                        List.of(new McpOAuthConsentService.FarmOption(UUID.randomUUID(), "Trại mẫu")),
                        URI.create("https://client.example.test/callback")));
        var connections = mock(McpConnectionService.class);
        when(connections.list(null)).thenReturn(List.of());
        return MockMvcBuilders.standaloneSetup(new McpOAuthBrowserController(consents, connections,
                        new McpOAuthConfiguration().mcpPageTemplates(messages)))
                .addFilters(new McpOAuthBoundaryFilter(properties)).build();
    }

    @ParameterizedTest
    @CsvSource({"PENDING,NOT_EXECUTED,true", "REJECTED,NOT_EXECUTED,false", "EXECUTED,SUCCEEDED,false"})
    void proposalPageKeepsDecisionsConditional(String state, String execution, boolean pending) throws Exception {
        var id = UUID.randomUUID();
        var proposals = mock(McpProposalService.class);
        var proposal = new McpProposalDtos.Response(id, "care_schedule.create", state, execution, null,
                Instant.parse("2026-12-02T10:00:00Z"), execution.equals("SUCCEEDED"), new TargetResource("CATTLE", id), null);
        when(proposals.page(null, id, Locale.forLanguageTag("vi"))).thenReturn(new McpProposalDtos.Page(proposal,
                id, id, "fixture-client", Map.of(), pending, pending, "Lịch chăm sóc", "17:00", "Trại mẫu", false,
                List.of(new McpProposalDtos.PreviewRow("Nội dung", "<script>not markup</script>"))));
        var response = proposalMvc(proposals).perform(get("/approvals/mcp/{id}", id).header("Accept-Language", "vi")
                        .requestAttr(CsrfToken.class.getName(), new DefaultCsrfToken("X-CSRF-TOKEN", "_csrf", "fixture-csrf")))
                .andExpect(status().isOk()).andReturn().getResponse();
        String html = response.getContentAsString(StandardCharsets.UTF_8);
        assertProposalStyle(response.getHeader("Content-Security-Policy"), html);
        assertThat(html).contains("class=\"review-fields\"", "&lt;script&gt;not markup&lt;/script&gt;")
                .doesNotContain("<script");
        if (pending) {
            assertThat(html).contains("class=\"actions\"", "action=\"/approvals/mcp/" + id + "/approve\"",
                    "action=\"/approvals/mcp/" + id + "/reject\"", "name=\"_csrf\" value=\"fixture-csrf\"");
        } else {
            assertThat(html).doesNotContain("class=\"actions\"", "<form");
        }
    }

    @Test
    void expiredPageHasStyleButNoDecisionForms() throws Exception {
        var id = UUID.randomUUID();
        var proposals = mock(McpProposalService.class);
        when(proposals.page(null, id, Locale.forLanguageTag("vi"))).thenThrow(new ProposalExpiredException());
        var response = proposalMvc(proposals).perform(get("/approvals/mcp/{id}", id).header("Accept-Language", "vi")
                        .requestAttr(CsrfToken.class.getName(), new DefaultCsrfToken("X-CSRF-TOKEN", "_csrf", "fixture-csrf")))
                .andExpect(status().isGone()).andReturn().getResponse();
        String html = response.getContentAsString(StandardCharsets.UTF_8);
        assertProposalStyle(response.getHeader("Content-Security-Policy"), html);
        assertThat(html).contains("<h1>Đề xuất đã hết hạn</h1>").doesNotContain("<form", "<script");
    }

    @Test
    void approvalLoginKeepsOriginalFormAndToken() throws Exception {
        var pages = new HumanApprovalSecurityConfiguration().approvalPageTemplates(messages());
        var response = MockMvcBuilders.standaloneSetup(new HumanApprovalController(pages)).build()
                .perform(get("/approvals/login").header("Accept-Language", "vi")
                        .requestAttr(CsrfToken.class.getName(), new DefaultCsrfToken("X-CSRF-TOKEN", "_csrf", "fixture-csrf")))
                .andExpect(status().isOk()).andReturn().getResponse();
        assertThat(response.getContentAsString(StandardCharsets.UTF_8))
                .contains("<h1>Phê duyệt yêu cầu</h1>", "<style>", "action=\"/approvals/login\"",
                        "class=\"primary\"", "name=\"_csrf\" value=\"fixture-csrf\"")
                .doesNotContain("<script");
    }

    @ParameterizedTest
    @CsvSource({"approve,code=fixture-code", "reject,error=access_denied"})
    void geminiHandoffStylesOnlyTheValidatedLink(String decision, String query) throws Exception {
        String callback = "https://oauth-redirect.googleusercontent.com/r/user_bound_custom-mcp-fixture?"
                + query + "&state=fixture%2Bstate";
        var properties = mock(McpOAuthProperties.class);
        when(properties.issuer()).thenReturn(URI.create("https://issuer.example.test/api/v1"));
        var consents = mock(McpOAuthConsentService.class);
        when(consents.decide(null, "fixture-client", "fixture-state", null, decision.equals("approve"))).thenReturn(callback);
        var mvc = MockMvcBuilders.standaloneSetup(new McpOAuthBrowserController(consents, mock(McpConnectionService.class),
                        new McpOAuthConfiguration().mcpPageTemplates(messages())))
                .addFilters(new McpOAuthBoundaryFilter(properties)).build();
        var response = mvc.perform(post("/mcp/consent").secure(true).with(request -> {
                            request.setServerName("issuer.example.test");
                            request.setServerPort(443);
                            return request;
                        })
                        .param("client_id", "fixture-client").param("state", "fixture-state").param("decision", decision)
                        .header("Accept-Language", "vi"))
                .andExpect(status().isOk()).andExpect(content().contentType("text/html;charset=UTF-8"))
                .andReturn().getResponse();
        String html = response.getContentAsString(StandardCharsets.UTF_8);
        assertThat(response.getHeaders("Content-Security-Policy")).singleElement();
        assertProposalStyle(response.getHeader("Content-Security-Policy"), html);
        assertThat(response.getHeader("Referrer-Policy")).isEqualTo("no-referrer");
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(response.getHeader("Location")).isNull();
        assertThat(html).contains("class=\"primary button-link\"", "rel=\"noreferrer\"",
                        "href=\"" + callback.replace("&", "&amp;") + "\"")
                .doesNotContain("<form", "<script", "http-equiv=\"refresh\"");
    }

    private static MockMvc proposalMvc(McpProposalService proposals) {
        return MockMvcBuilders.standaloneSetup(new McpApprovalController(proposals, mock(McpApprovalService.class),
                new McpOAuthConfiguration().mcpPageTemplates(messages()))).build();
    }

    private static ResourceBundleMessageSource messages() {
        var messages = new ResourceBundleMessageSource();
        messages.setBasename("messages");
        messages.setDefaultEncoding(StandardCharsets.UTF_8.name());
        return messages;
    }

    private static void assertProposalStyle(String policy, String html) throws Exception {
        var style = STYLE.matcher(html);
        assertThat(style.find()).isTrue();
        var css = style.group(1).replace("\r\n", "\n").replace('\r', '\n');
        var hash = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256")
                .digest(css.getBytes(StandardCharsets.UTF_8)));
        assertThat(style.find()).isFalse();
        assertThat(policy.split(";\\s*")).containsExactlyInAnyOrder("default-src 'none'", "base-uri 'none'",
                "frame-ancestors 'none'", "form-action 'self'", "object-src 'none'", "style-src 'sha256-" + hash + "'");
    }
}
