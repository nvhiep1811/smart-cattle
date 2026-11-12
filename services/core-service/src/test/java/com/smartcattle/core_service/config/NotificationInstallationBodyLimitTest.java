package com.smartcattle.core_service.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import static org.assertj.core.api.Assertions.assertThat;

class NotificationInstallationBodyLimitTest {
    @Test void boundedInstallationMutationsRejectKnownAndChunkedBodies() throws Exception {
        for (String method : new String[]{"PUT", "DELETE", "POST"}) for (boolean chunked : new boolean[]{true, false}) {
            var request = request(method, chunked, 16385);
            var response = new MockHttpServletResponse(); var chain = new MockFilterChain();
            filter().doFilter(request, response, chain);
            assertThat(response.getStatus()).as(method + " chunked=" + chunked).isEqualTo(413);
            assertThat(chain.getRequest()).isNull();
        }
    }
    @Test void exactLimitIsPreservedForMvc() throws Exception {
        for (String method : new String[]{"PUT", "DELETE", "POST"}) {
            var response = new MockHttpServletResponse(); var chain = new MockFilterChain();
            filter().doFilter(request(method, true, 16384), response, chain);
            assertThat(response.getStatus()).isEqualTo(200);
            assertThat(chain.getRequest().getInputStream().readAllBytes()).hasSize(16384);
        }
    }
    @Test void unrelatedPutAndDeleteBehaviorIsUnchanged() throws Exception {
        for (String method : new String[]{"PUT", "DELETE"}) {
            var request = request(method, true, 16385); request.setRequestURI("/api/v1/unrelated/fixture");
            var response = new MockHttpServletResponse(); var chain = new MockFilterChain();
            filter().doFilter(request, response, chain);
            assertThat(chain.getRequest()).isSameAs(request);
        }
    }
    private AuthRequestBodySizeLimitFilter filter() { return new AuthRequestBodySizeLimitFilter(new ObjectMapper(), 16384, 1048576); }
    private MockHttpServletRequest request(String method, boolean chunked, int size) {
        var request = new MockHttpServletRequest() {
            @Override public long getContentLengthLong() { return chunked ? -1 : super.getContentLengthLong(); }
        };
        request.setMethod(method); request.setContextPath("/api/v1");
        request.setRequestURI("/api/v1/notification-installations/fixture" + (method.equals("POST") ? "/secret-rotations" : ""));
        request.setContent(new byte[size]); request.setContentType("application/json"); return request;
    }
}
