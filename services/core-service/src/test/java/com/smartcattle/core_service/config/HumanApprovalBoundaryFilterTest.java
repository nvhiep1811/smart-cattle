package com.smartcattle.core_service.config;

import com.smartcattle.core_service.domain.business_tool.service.HumanApprovalSessionPolicy;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class HumanApprovalBoundaryFilterTest {
    private HumanApprovalBoundaryFilter filter() {
        var policy = mock(HumanApprovalSessionPolicy.class);
        when(policy.origin()).thenReturn(URI.create("https://core.example.test"));
        return new HumanApprovalBoundaryFilter(policy);
    }
    private MockHttpServletRequest request(String content) {
        var request = new MockHttpServletRequest("POST", "/approvals/login");
        request.setScheme("https"); request.setSecure(true); request.setServerName("core.example.test"); request.setServerPort(443);
        request.setContentType("application/x-www-form-urlencoded"); request.setContent(content.getBytes(StandardCharsets.UTF_8));
        return request;
    }
    @Test void malformedDuplicateOrUnknownFieldsStopBeforeAuthentication() throws Exception {
        for (String content : new String[]{"username=one&username=two", "username=%ZZ", "redirect=https://foreign.example"}) {
            var response = new MockHttpServletResponse(); var called = new AtomicBoolean();
            filter().doFilter(request(content), response, (req, res) -> called.set(true));
            assertThat(response.getStatus()).isEqualTo(400); assertThat(called).isFalse();
        }
    }
    @Test void downstreamProgrammingFailureIsNotMisreportedAsMalformedForm() {
        var response = new MockHttpServletResponse();
        assertThatThrownBy(() -> filter().doFilter(request("username=fixture&password=fixture"), response,
                (req, res) -> { throw new IllegalArgumentException("domain failure"); }))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("domain failure");
    }
}
