package com.smartcattle.core_service.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import static org.assertj.core.api.Assertions.assertThat;

class ClinicalCommandBodyLimitTest {
    private static final int LIMIT = 64 * 1024;
    private final ObjectMapper json = new ObjectMapper();

    @ParameterizedTest
    @ValueSource(strings = {"care-records/fixture/corrections", "care-records/fixture/void",
            "health-records/fixture/corrections", "health-records/fixture/void",
            "treatment-records/fixture/corrections", "treatment-records/fixture/void", "treatment-records/fixture/complete",
            "vaccination-records/fixture/corrections", "vaccination-records/fixture/void"})
    void rejectsOversizedClinicalCommandsBeforeParsingForKnownAndUnknownLength(String path) throws Exception {
        for (boolean chunked : new boolean[]{false, true}) {
            var response = new MockHttpServletResponse();
            var chain = new MockFilterChain();
            filter().doFilter(request(path, new byte[LIMIT + 1], chunked), response, chain);
            assertThat(response.getStatus()).as(path + " chunked=" + chunked).isEqualTo(413);
            assertThat(json.readTree(response.getContentAsByteArray()).path("code").asText()).isEqualTo("REQUEST_TOO_LARGE");
            assertThat(chain.getRequest()).isNull();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"care-records/fixture/corrections", "care-records/fixture/void",
            "health-records/fixture/corrections", "health-records/fixture/void",
            "treatment-records/fixture/corrections", "treatment-records/fixture/void", "treatment-records/fixture/complete",
            "vaccination-records/fixture/corrections", "vaccination-records/fixture/void"})
    void preservesExactClinicalBoundaryForMvc(String path) throws Exception {
        byte[] body = new byte[LIMIT];
        var chain = new MockFilterChain();
        var response = new MockHttpServletResponse();
        filter().doFilter(request(path, body, true), response, chain);
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(chain.getRequest().getInputStream().readAllBytes()).containsExactly(body);
    }

    @Test void worstCaseEscapedValidTextFitsClinicalBudget() throws Exception {
        String escaped = String.valueOf((char) 1).repeat(2000);
        byte[] body = json.writeValueAsBytes(Map.of("expectedVersion", 0, "reason", escaped,
                "values", Map.of("content", escaped, "result", escaped, "note", escaped)));
        assertThat(body.length).isGreaterThan(16384).isLessThan(LIMIT);
        var chain = new MockFilterChain();
        var response = new MockHttpServletResponse();
        filter().doFilter(request("care-records/fixture/corrections", body, true), response, chain);
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(chain.getRequest().getInputStream().readAllBytes()).containsExactly(body);
    }

    @Test void leavesExistingImageUploadBudgetUnchanged() throws Exception {
        var chain = new MockFilterChain();
        filter().doFilter(request("diagnoses/previews", new byte[LIMIT + 1], true), new MockHttpServletResponse(), chain);
        assertThat(chain.getRequest()).isNotNull();
    }

    private AuthRequestBodySizeLimitFilter filter() {
        return new AuthRequestBodySizeLimitFilter(json, 16384, 1048576);
    }
    private MockHttpServletRequest request(String path, byte[] body, boolean chunked) {
        var request = new MockHttpServletRequest() {
            @Override public int getContentLength() { return chunked ? -1 : super.getContentLength(); }
            @Override public long getContentLengthLong() { return chunked ? -1 : super.getContentLengthLong(); }
        };
        request.setMethod("POST");
        request.setRequestURI("/api/v1/" + path);
        request.setContextPath("/api/v1");
        request.setContentType("application/json");
        request.setContent(body);
        return request;
    }
}
