package com.smartcattle.core_service.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;
import java.nio.charset.StandardCharsets;
import static org.assertj.core.api.Assertions.*;

class FarmAiRequestBoundaryFilterTest {
    @Test void metadataAndMutationResponsesAreNeverCachedOrLeakedAsReferrers() throws Exception {
        for (String method : new String[]{"GET", "PUT"}) {
            var request = request(true, 2); request.setMethod(method);
            var response = new MockHttpServletResponse();
            new FarmAiRequestBoundaryFilter(JsonMapper.builder().build()).doFilter(request, response, (a, b) -> { });
            assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
            assertThat(response.getHeader("Referrer-Policy")).isEqualTo("no-referrer");
        }
    }
    private MockHttpServletRequest request(boolean secure, int size) {
        var request = new MockHttpServletRequest("PUT", "/api/v1/farms/fixture/ai-provider-keys/OPENAI");
        request.setContextPath("/api/v1"); request.setSecure(secure); request.setContent(new byte[size]); return request;
    }
    @Test void plaintextAndForgedForwardedHeaderNeverReachController() throws Exception {
        var request = request(false, 2); request.addHeader("Forwarded", "proto=https");
        var response = new MockHttpServletResponse();
        new FarmAiRequestBoundaryFilter(JsonMapper.builder().build()).doFilter(request, response,
                (a, b) -> fail("secret passed over untrusted transport"));
        assertThat(response.getStatus()).isEqualTo(400);
    }
    @Test void oversizedUnspecifiedOrMisleadingContentLengthIsRejectedBeforeParsing() throws Exception {
        for (String header : new String[]{null, "2", "8193", "nope", "999999999999999999999999"}) {
            var request = request(true, 8193); if (header != null) request.addHeader("Content-Length", header);
            var response = new MockHttpServletResponse();
            new FarmAiRequestBoundaryFilter(JsonMapper.builder().build()).doFilter(request, response,
                    (a, b) -> fail("oversized secret body passed through"));
            assertThat(response.getStatus()).isIn(400, 413);
        }
    }
    @Test void boundedBodyIsReadableAndGetAndOtherRoutesStayUnchanged() throws Exception {
        var request = request(true, 2); request.setContent("{}".getBytes(StandardCharsets.UTF_8));
        new FarmAiRequestBoundaryFilter(JsonMapper.builder().build()).doFilter(request, new MockHttpServletResponse(),
                (a, b) -> assertThat(a.getInputStream().readAllBytes()).containsExactly((byte)'{', (byte)'}'));
        var metadata = new MockHttpServletRequest("GET", "/api/v1/farms/fixture/ai-settings");
        metadata.setContextPath("/api/v1");
        new FarmAiRequestBoundaryFilter(JsonMapper.builder().build()).doFilter(metadata, new MockHttpServletResponse(),
                (a, b) -> assertThat(a).isSameAs(metadata));
    }
}
