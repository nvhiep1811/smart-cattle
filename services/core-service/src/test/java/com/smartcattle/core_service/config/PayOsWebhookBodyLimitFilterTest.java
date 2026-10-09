package com.smartcattle.core_service.config;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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

    @ParameterizedTest
    @ValueSource(strings = {"/webhooks/%70ayos", "/%77ebhooks/payos", "/webhooks/pa%79os"})
    void rejectsOversizedEncodedWebhookWithContextPath(String path) throws Exception {
        var filter = new PayOsWebhookBodyLimitFilter(8);
        var request = new MockHttpServletRequest("POST", "/api/v1" + path);
        request.setContextPath("/api/v1");
        request.setContent(new byte[9]);
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(chain.getRequest()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/webhooks/payos", "/webhooks/%70ayos", "/%77ebhooks/payos"})
    void rejectsOversizedChunkedWebhookWithoutContentLength(String path) throws Exception {
        var filter = new PayOsWebhookBodyLimitFilter(8);
        var request = new MockHttpServletRequest("POST", "/api/v1" + path) {
            @Override public int getContentLength() { return -1; }
            @Override public long getContentLengthLong() { return -1; }
        };
        request.setContextPath("/api/v1");
        request.addHeader("Transfer-Encoding", "chunked");
        request.setContent(new byte[9]);
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(chain.getRequest()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/webhooks/%70ayos", "/%77ebhooks/payos"})
    void preservesExactLimitEncodedChunkedBodyForDownstreamReader(String path) throws Exception {
        var filter = new PayOsWebhookBodyLimitFilter(8);
        var request = new MockHttpServletRequest("POST", "/api/v1" + path) {
            @Override public int getContentLength() { return -1; }
            @Override public long getContentLengthLong() { return -1; }
        };
        byte[] body = {1, 2, 3, 4, 5, 6, 7, 8};
        request.setContextPath("/api/v1");
        request.addHeader("Transfer-Encoding", "chunked");
        request.setContent(body);
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(chain.getRequest()).isNotNull();
        assertThat(chain.getRequest().getInputStream().readAllBytes()).containsExactly(body);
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
