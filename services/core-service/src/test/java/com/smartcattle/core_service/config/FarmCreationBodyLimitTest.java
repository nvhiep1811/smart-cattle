package com.smartcattle.core_service.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

class FarmCreationBodyLimitTest {
    private static final int LIMIT = 16384;

    @Test void oversizedFarmCreationIsRejectedBeforeParsing() throws Exception {
        var request = request(new byte[LIMIT + 1], false);
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();
        filter().doFilter(request, response, chain);
        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(new ObjectMapper().readTree(response.getContentAsByteArray()).path("code").asText())
                .isEqualTo("REQUEST_TOO_LARGE");
        assertThat(chain.getRequest()).isNull();
    }

    @Test void chunkedFarmCreationIsAlsoBounded() throws Exception {
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();
        filter().doFilter(request(new byte[LIMIT + 1], true), response, chain);
        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(new ObjectMapper().readTree(response.getContentAsByteArray()).path("code").asText())
                .isEqualTo("REQUEST_TOO_LARGE");
        assertThat(chain.getRequest()).isNull();
    }

    @Test void exactLimitIsPreservedForMvc() throws Exception {
        byte[] body = new byte[LIMIT];
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();
        filter().doFilter(request(body, true), response, chain);
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(chain.getRequest().getInputStream().readAllBytes()).containsExactly(body);
    }

    @Test void setupPatchRejectsOversizeKnownAndChunkedBodiesBeforeParsing() throws Exception {
        for (boolean chunked : new boolean[]{false, true}) {
            var request = request(new byte[LIMIT + 1], chunked);
            request.setMethod("PATCH"); request.setRequestURI("/api/v1/farms/fixture/setup");
            var response = new MockHttpServletResponse(); var chain = new MockFilterChain();
            filter().doFilter(request, response, chain);
            assertThat(response.getStatus()).isEqualTo(413);
            assertThat(chain.getRequest()).isNull();
        }
    }

    @Test void setupPatchPreservesExactLimitAndDoesNotMatchOtherFarmRoutes() throws Exception {
        for (String path : new String[]{"/api/v1/farms/fixture/setup", "/api/v1/farms/fixture/other"}) {
            byte[] body = new byte[path.endsWith("/setup") ? LIMIT : LIMIT + 1];
            var request = request(body, true);
            request.setMethod("PATCH"); request.setRequestURI(path);
            var response = new MockHttpServletResponse(); var chain = new MockFilterChain();
            filter().doFilter(request, response, chain);
            assertThat(response.getStatus()).isEqualTo(200);
            assertThat(chain.getRequest().getInputStream().readAllBytes()).containsExactly(body);
        }
    }

    private AuthRequestBodySizeLimitFilter filter() {
        return new AuthRequestBodySizeLimitFilter(new ObjectMapper(), LIMIT, 1048576);
    }

    private MockHttpServletRequest request(byte[] body, boolean chunked) {
        var request = new MockHttpServletRequest() {
            @Override public int getContentLength() { return chunked ? -1 : super.getContentLength(); }
            @Override public long getContentLengthLong() { return chunked ? -1 : super.getContentLengthLong(); }
        };
        request.setMethod("POST");
        request.setRequestURI("/api/v1/farms");
        request.setContextPath("/api/v1");
        request.setContentType("application/json");
        request.setContent(body);
        return request;
    }
}
