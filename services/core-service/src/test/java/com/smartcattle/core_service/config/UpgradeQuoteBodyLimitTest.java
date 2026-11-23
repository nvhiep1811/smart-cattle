package com.smartcattle.core_service.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

class UpgradeQuoteBodyLimitTest {
    @Test void quotePostRejectsBothKnownAndChunkedOversizedBodies() throws Exception {
        for (boolean chunked : new boolean[]{false, true}) {
            var response = new MockHttpServletResponse(); var chain = new MockFilterChain();
            new AuthRequestBodySizeLimitFilter(new ObjectMapper(), 16384, 1048576)
                    .doFilter(request(new byte[16385], chunked), response, chain);
            assertThat(response.getStatus()).isEqualTo(413);
            assertThat(chain.getRequest()).isNull();
        }
    }

    @Test void exactLimitReachesControllerIntact() throws Exception {
        byte[] body = new byte[16384];
        var response = new MockHttpServletResponse(); var chain = new MockFilterChain();
        new AuthRequestBodySizeLimitFilter(new ObjectMapper(), 16384, 1048576)
                .doFilter(request(body, true), response, chain);
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(chain.getRequest().getInputStream().readAllBytes()).containsExactly(body);
    }

    @Test void acceptanceAlsoRejectsOversizedKnownAndChunkedBodiesBeforeMvc() throws Exception {
        for (boolean chunked : new boolean[]{false,true}) {
            var request = request(new byte[16385],chunked);
            request.setRequestURI("/api/v1/farms/fixture/subscription/upgrade-quotes/quote/accept");
            var response = new MockHttpServletResponse(); var chain = new MockFilterChain();
            new AuthRequestBodySizeLimitFilter(new ObjectMapper(),16384,1048576).doFilter(request,response,chain);
            assertThat(response.getStatus()).isEqualTo(413);
            assertThat(chain.getRequest()).isNull();
        }
    }

    @Test void checkoutRejectsOversizedKnownAndChunkedBodiesBeforeMvc() throws Exception {
        for (boolean chunked:new boolean[]{false,true}) {
            var request=request(new byte[16385],chunked);
            request.setRequestURI("/api/v1/farms/fixture/subscription/upgrade-quotes/quote/checkout");
            var response=new MockHttpServletResponse();var chain=new MockFilterChain();
            new AuthRequestBodySizeLimitFilter(new ObjectMapper(),16384,1048576).doFilter(request,response,chain);
            assertThat(response.getStatus()).isEqualTo(413);
            assertThat(chain.getRequest()).isNull();
        }
    }

    private MockHttpServletRequest request(byte[] body, boolean chunked) {
        var request = new MockHttpServletRequest() {
            @Override public int getContentLength() { return chunked ? -1 : super.getContentLength(); }
            @Override public long getContentLengthLong() { return chunked ? -1 : super.getContentLengthLong(); }
        };
        request.setMethod("POST"); request.setContextPath("/api/v1");
        request.setRequestURI("/api/v1/farms/fixture/subscription/upgrade-quotes");
        request.setContentType("application/json"); request.setContent(body);
        return request;
    }
}
