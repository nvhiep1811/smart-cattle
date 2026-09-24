package com.smartcattle.core_service.config;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

class PayOsWebhookBodyLimitFilterTest {

    @Test
    void rejectsAnOversizedPayOsWebhookBeforeTheControllerReadsTheBody() throws Exception {
        var filter = new PayOsWebhookBodyLimitFilter(8);
        var request = new MockHttpServletRequest("POST", "/webhooks/payos");
        request.setContent(new byte[9]);
        var response = new MockHttpServletResponse();
        FilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(((MockFilterChain) chain).getRequest()).isNull();
    }

    @Test
    void passesAnInLimitPayOsWebhookThroughTheFilter() throws Exception {
        var filter = new PayOsWebhookBodyLimitFilter(8);
        var request = new MockHttpServletRequest("POST", "/webhooks/payos");
        request.setContent(new byte[8]);
        var response = new MockHttpServletResponse();
        FilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(((MockFilterChain) chain).getRequest()).isNotNull();
    }

    @Test
    void ignoresOtherRoutes() throws Exception {
        var filter = new PayOsWebhookBodyLimitFilter(8);
        var request = new MockHttpServletRequest("POST", "/auth/login");
        request.setContent(new byte[9]);
        var response = new MockHttpServletResponse();
        FilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(((MockFilterChain) chain).getRequest()).isNotNull();
    }
}
