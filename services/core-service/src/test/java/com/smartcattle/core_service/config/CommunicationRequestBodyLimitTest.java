package com.smartcattle.core_service.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

class CommunicationRequestBodyLimitTest {
    private static final int LIMIT = 64 * 1024;
    private final ObjectMapper json = new ObjectMapper();

    @ParameterizedTest
    @CsvSource({
            "POST,/farm-chat/conversations", "POST,/farm-chat/conversations/fixture/messages",
            "POST,/support-conversations", "POST,/support-conversations/fixture/messages",
            "POST,/admin/support-conversations/fixture/messages", "POST,/support-tickets",
            "POST,/support-tickets/fixture/messages", "POST,/support-tickets/fixture/accept",
            "POST,/support-tickets/fixture/reopen", "POST,/admin/support-tickets/fixture/messages",
            "PATCH,/admin/support-tickets/fixture/status", "PATCH,/admin/support-tickets/fixture/assignment",
            "PATCH,/admin/support-tickets/fixture/classification"
    })
    void rejectsOversizedBodiesBeforeMvcForKnownAndUnknownLength(String method, String path) throws Exception {
        for (boolean chunked : new boolean[]{false, true}) {
            var response = new MockHttpServletResponse();
            var chain = new MockFilterChain();
            filter().doFilter(request(method, path, new byte[LIMIT + 1], chunked), response, chain);
            assertThat(response.getStatus()).as(method + " " + path + " chunked=" + chunked).isEqualTo(413);
            assertThat(chain.getRequest()).isNull();
            assertThat(response.getContentType()).startsWith("application/json");
            assertThat(json.readTree(response.getContentAsByteArray()))
                    .isEqualTo(json.valueToTree(ApiResponse.error(ErrorCode.REQUEST_TOO_LARGE)));
        }
    }

    @ParameterizedTest
    @CsvSource({
            "POST,/farm-chat/conversations", "POST,/farm-chat/conversations/fixture/messages",
            "POST,/support-conversations", "POST,/support-conversations/fixture/messages",
            "POST,/admin/support-conversations/fixture/messages", "POST,/support-tickets",
            "POST,/support-tickets/fixture/messages", "POST,/support-tickets/fixture/accept",
            "POST,/support-tickets/fixture/reopen", "POST,/admin/support-tickets/fixture/messages",
            "PATCH,/admin/support-tickets/fixture/status", "PATCH,/admin/support-tickets/fixture/assignment",
            "PATCH,/admin/support-tickets/fixture/classification"
    })
    void preservesExactBoundaryForMvcForKnownAndUnknownLength(String method, String path) throws Exception {
        byte[] body = (" ".repeat(LIMIT - 2) + "{}").getBytes(StandardCharsets.UTF_8);
        for (boolean chunked : new boolean[]{false, true}) {
            var chain = new MockFilterChain();
            var response = new MockHttpServletResponse();
            filter().doFilter(request(method, path, body, chunked), response, chain);
            assertThat(response.getStatus()).isEqualTo(200);
            assertThat(chain.getRequest()).isNotNull();
            assertThat(chain.getRequest().getInputStream().readAllBytes()).containsExactly(body);
            assertThat(chain.getRequest().getContentLengthLong()).isEqualTo(LIMIT);
        }
    }

    @Test
    void validMaximumEscapedChatAndSupportPayloadsFitWithoutTruncation() throws Exception {
        String escaped = "\\u4e00".repeat(10000);
        String ids = String.join(",", IntStream.rangeClosed(1, 49)
                .mapToObj(index -> "\"" + new UUID(0, index) + "\"").toList());
        String attachments = String.join(",", IntStream.rangeClosed(1, 5)
                .mapToObj(index -> "\"" + new UUID(1, index) + "\"").toList());
        Map<String, String> bodies = Map.of(
                "/farm-chat/conversations", "{\"conversationType\":\"GROUP\",\"title\":\"" + "\\u4e00".repeat(160)
                        + "\",\"memberMembershipIds\":[" + ids + "],\"initialMessage\":\"" + escaped + "\"}",
                "/support-tickets", "{\"title\":\"" + "\\u4e00".repeat(200) + "\",\"content\":\"" + escaped
                        + "\",\"category\":\"TECHNICAL\",\"priority\":\"NORMAL\",\"attachmentDraftId\":\""
                        + new UUID(2, 1) + "\",\"attachmentIds\":[" + attachments + "]}",
                "/support-conversations", "{\"content\":\"" + escaped + "\",\"attachmentDraftId\":\""
                        + new UUID(2, 1) + "\",\"attachmentIds\":[" + attachments + "]}");
        for (var entry : bodies.entrySet()) {
            byte[] body = entry.getValue().getBytes(StandardCharsets.UTF_8);
            assertThat(body.length).isGreaterThan(16384).isLessThan(LIMIT);
            var response = new MockHttpServletResponse();
            var chain = new MockFilterChain();
            filter().doFilter(request("POST", entry.getKey(), body, true), response, chain);
            assertThat(response.getStatus()).isEqualTo(200);
            assertThat(chain.getRequest().getInputStream().readAllBytes()).containsExactly(body);
        }
    }

    @Test
    void unrelatedMethodsPathsAndUploadBudgetsAreUnchanged() throws Exception {
        for (String path : List.of("/farm-chat/conversations/fixture/messages/export", "/support-tickets-extra",
                "/admin/support-tickets/fixture/other", "/attachments/uploads")) {
            var chain = new MockFilterChain();
            filter().doFilter(request("POST", path, new byte[LIMIT + 1], true), new MockHttpServletResponse(), chain);
            assertThat(chain.getRequest()).as(path).isNotNull();
        }
        var chain = new MockFilterChain();
        filter().doFilter(request("GET", "/support-tickets", new byte[LIMIT + 1], true),
                new MockHttpServletResponse(), chain);
        assertThat(chain.getRequest()).isNotNull();
    }

    @Test
    void encodedRouteSegmentsUseTheSameBudget() throws Exception {
        var chain = new MockFilterChain();
        var response = new MockHttpServletResponse();
        filter().doFilter(request("POST", "/farm-chat/conversations/%66ixture/messages", new byte[LIMIT + 1], true),
                response, chain);
        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(chain.getRequest()).isNull();
    }

    private AuthRequestBodySizeLimitFilter filter() {
        return new AuthRequestBodySizeLimitFilter(json, 16384, 1048576);
    }

    private MockHttpServletRequest request(String method, String path, byte[] body, boolean chunked) {
        var request = new MockHttpServletRequest() {
            @Override public int getContentLength() { return chunked ? -1 : super.getContentLength(); }
            @Override public long getContentLengthLong() { return chunked ? -1 : super.getContentLengthLong(); }
        };
        request.setMethod(method);
        request.setContextPath("/api/v1");
        request.setRequestURI("/api/v1" + path);
        request.setContentType("application/json");
        request.setContent(body);
        return request;
    }
}
