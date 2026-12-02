package com.smartcattle.core_service.config;

import com.smartcattle.core_service.domain.mcp.controller.McpOAuthBrowserController;
import com.smartcattle.core_service.domain.mcp.service.McpConnectionService;
import com.smartcattle.core_service.domain.mcp.service.McpOAuthConsentService;
import com.smartcattle.core_service.integration.mcp.McpOAuthBoundaryFilter;
import com.smartcattle.core_service.integration.mcp.McpOAuthProperties;
import java.net.URI;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class McpOAuthBrowserHandoffTest {
    private static final String GEMINI = "https://oauth-redirect.googleusercontent.com/r/user_bound_custom-mcp-fixture";
    private final McpOAuthConsentService consents = mock(McpOAuthConsentService.class);
    private final MockMvc mvc = mvc();

    @Test void geminiApprovalEndsFormNavigationAndOffersTheValidatedCallbackAsALink() throws Exception {
        String target = GEMINI + "?code=fixture-code&state=fixture%2Bstate";
        submit("approve", target).andExpect(status().isOk())
                .andExpect(header().doesNotExist("Location"))
                .andExpect(header().stringValues("Referrer-Policy", "no-referrer"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Content-Security-Policy", containsString("default-src 'none'")))
                .andExpect(content().contentType("text/html;charset=UTF-8"))
                .andExpect(content().string(containsString("href=\"" + GEMINI + "?code=fixture-code&amp;state=fixture%2Bstate\"")))
                .andExpect(content().string(not(containsString("<form"))))
                .andExpect(content().string(not(containsString("<script"))));
    }

    @Test void geminiDenialOffersTheValidatedErrorCallbackWithoutACode() throws Exception {
        submit("reject", GEMINI + "?error=access_denied&state=fixture-state").andExpect(status().isOk())
                .andExpect(content().string(containsString("href=\"" + GEMINI + "?error=access_denied&amp;state=fixture-state\"")))
                .andExpect(content().string(not(containsString("code="))));
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://chatgpt.com/connector/oauth/fixture", "https://claude.ai/api/mcp/auth_callback",
            "http://127.0.0.1:6276/oauth/callback", "https://oauth-redirect.googleusercontent.com.example.test/r/user_bound_custom-mcp-fixture",
            "https://oauth-redirect.googleusercontent.com/r/other-fixture"})
    void otherRegisteredCallbacksKeepSeeOther(String callback) throws Exception {
        String target = callback + "?code=fixture-code&state=fixture-state";
        submit("approve", target).andExpect(status().is(303)).andExpect(header().string("Location", target));
    }

    private ResultActions submit(String decision, String target) throws Exception {
        when(consents.decide(null, "fixture-client", "server-state", null, "approve".equals(decision))).thenReturn(target);
        return mvc.perform(post("/mcp/consent").secure(true)
                .with(request -> { request.setServerName("issuer.example.test"); request.setServerPort(443); return request; })
                .param("client_id", "fixture-client").param("state", "server-state").param("decision", decision));
    }

    private MockMvc mvc() {
        var messages = new ResourceBundleMessageSource();
        messages.setBasename("messages");
        var properties = mock(McpOAuthProperties.class);
        when(properties.issuer()).thenReturn(URI.create("https://issuer.example.test/api/v1"));
        return MockMvcBuilders.standaloneSetup(new McpOAuthBrowserController(consents, mock(McpConnectionService.class),
                new McpOAuthConfiguration().mcpPageTemplates(messages)))
                .addFilters(new McpOAuthBoundaryFilter(properties)).build();
    }
}
