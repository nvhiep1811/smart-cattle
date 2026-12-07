package com.smartcattle.core_service.config;

import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.business_tool.api.BusinessActionPayloads.TargetResource;
import com.smartcattle.core_service.domain.business_tool.controller.HumanApprovalController;
import com.smartcattle.core_service.domain.business_tool.proposal.ProposalExpiredException;
import com.smartcattle.core_service.domain.mcp.controller.McpApprovalController;
import com.smartcattle.core_service.domain.mcp.controller.McpOAuthBrowserController;
import com.smartcattle.core_service.domain.mcp.dto.McpGrantDtos.Connection;
import com.smartcattle.core_service.domain.mcp.dto.McpProposalDtos;
import com.smartcattle.core_service.domain.mcp.repository.McpGrantRepository;
import com.smartcattle.core_service.domain.mcp.service.McpApprovalService;
import com.smartcattle.core_service.domain.mcp.service.McpBrowserSessionPolicy;
import com.smartcattle.core_service.domain.mcp.service.McpConnectionService;
import com.smartcattle.core_service.domain.mcp.service.McpOAuthConsentService;
import com.smartcattle.core_service.domain.mcp.service.McpProposalService;
import com.smartcattle.core_service.integration.mcp.McpOAuthBoundaryFilter;
import com.smartcattle.core_service.integration.mcp.McpOAuthProperties;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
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
    private static final Instant EXPIRES = Instant.parse("2026-12-02T10:05:00Z");
    private final MockMvc mvc = mvc(List.of(new Connection(UUID.randomUUID(), "fixture-client", "Trại mẫu",
            "mcp.read mcp.propose", EXPIRES, null)));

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
                        "frame-ancestors 'none'", formPolicy, "object-src 'none'", "style-src 'sha256-" + hash + "'", "img-src data:"));
        assertFavicon(html);
        assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(html).contains("<h1>" + heading + "</h1>", "action=\"" + action + "\"",
                "name=\"_csrf\" value=\"fixture-csrf\"").doesNotContain("<script");
    }

    private MockMvc mvc(List<Connection> stored) {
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
        var actor = new User();
        actor.setId(UUID.randomUUID());
        var browser = mock(McpBrowserSessionPolicy.class);
        when(browser.require(null)).thenReturn(actor);
        var grants = mock(McpGrantRepository.class);
        when(grants.connections(actor.getId())).thenReturn(stored);
        var connections = new McpConnectionService(browser, grants, Clock.fixed(EXPIRES.minusSeconds(1), ZoneOffset.UTC));
        return MockMvcBuilders.standaloneSetup(new McpOAuthBrowserController(consents, connections,
                        new McpOAuthConfiguration().mcpPageTemplates(messages)))
                .addFilters(new McpOAuthBoundaryFilter(properties)).build();
    }

    @Test
    void connectionsTellUsersWhenAStoredGrantHasExpiredWithoutMislabelingRevocation() throws Exception {
        var active = new Connection(UUID.randomUUID(), "in-date", "Trại mẫu", "mcp.read", EXPIRES, null);
        var expired = new Connection(UUID.randomUUID(), "at-deadline", "Trại mẫu", "mcp.read", EXPIRES.minusSeconds(1), null);
        var revoked = new Connection(UUID.randomUUID(), "was-revoked", "Trại mẫu", "mcp.read", EXPIRES.minusSeconds(2), EXPIRES.minusSeconds(3));
        var response = mvc(List.of(active, expired, revoked)).perform(get("/mcp/connections").secure(true)
                        .header("Accept-Language", "vi")
                        .requestAttr(CsrfToken.class.getName(), new DefaultCsrfToken("X-CSRF-TOKEN", "_csrf", "fixture-csrf"))
                        .with(request -> {
                            request.setServerName("issuer.example.test");
                            request.setServerPort(443);
                            return request;
                        }))
                .andExpect(status().isOk()).andReturn().getResponse();
        String html = response.getContentAsString(StandardCharsets.UTF_8);
        String expiredMessage = "Đã hết hạn. Để tiếp tục, hãy kết nối lại trong ứng dụng AI.";
        var cards = Pattern.compile("<section class=\"panel\">(.*?)</section>", Pattern.DOTALL)
                .matcher(html).results().map(match -> match.group(1)).toList();
        assertThat(cards).hasSize(3);
        assertThat(cards.get(0)).contains("in-date").doesNotContain(expiredMessage, "Đã thu hồi.");
        assertThat(cards.get(1)).contains("at-deadline", expiredMessage).doesNotContain("Đã thu hồi.");
        assertThat(cards.get(2)).contains("was-revoked", "Đã thu hồi.").doesNotContain(expiredMessage, "/revoke");
    }

    @ParameterizedTest
    @CsvSource({
            "vi,Đọc dữ liệu trong phạm vi quyền hiện có của bạn,Tạo đề xuất để bạn xem và phê duyệt sau,02/12/2026 10:05",
            "en,Read data within your current permissions,Create proposals for your later review and approval,'Dec 2, 2026 10:05'"
    })
    void connectionsShowLocalizedPermissionsAndReadableUtcExpiry(String language, String read, String propose,
            String expiry) throws Exception {
        var response = mvc.perform(get("/mcp/connections").secure(true).header("Accept-Language", language)
                        .requestAttr(CsrfToken.class.getName(), new DefaultCsrfToken("X-CSRF-TOKEN", "_csrf", "fixture-csrf"))
                        .with(request -> {
                            request.setServerName("issuer.example.test");
                            request.setServerPort(443);
                            return request;
                        }))
                .andExpect(status().isOk()).andReturn().getResponse();
        assertThat(response.getContentAsString(StandardCharsets.UTF_8))
                .contains("<li>" + read + "</li>", "<li>" + propose + "</li>", "(UTC)",
                        "<time datetime=\"2026-12-02T10:05:00Z\">" + expiry + "</time>")
                .doesNotContain("mcp.read", "mcp.propose", "offline_access");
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
        assertThat(html).contains("class=\"review-fields\"", "&lt;script&gt;not markup&lt;/script&gt;",
                        "<time datetime=\"2026-12-02T10:00:00Z\">17:00</time>")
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
                "frame-ancestors 'none'", "form-action 'self'", "object-src 'none'", "style-src 'sha256-" + hash + "'", "img-src data:");
        assertFavicon(html);
    }

    private static void assertFavicon(String html) throws Exception {
        var icon = Pattern.compile("<link rel=\"icon\" type=\"image/png\" sizes=\"32x32\" href=\"data:image/png;base64,([^\"]+)\">").matcher(html);
        assertThat(icon.find()).as("MCP page uses a local SmartCattle favicon").isTrue();
        var image = ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(icon.group(1))));
        assertThat(image).isNotNull();
        assertThat(image.getWidth()).isEqualTo(32);
        assertThat(image.getHeight()).isEqualTo(32);
    }
}
