package com.smartcattle.core_service.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;

class AuthRequestBodySizeLimitFilterTest {
    private static final int AUTH_BODY_LIMIT = 16 * 1024;
    private static final int PASSKEY_BODY_LIMIT = 1024 * 1024;

    private AuthRequestBodySizeLimitFilter filter() {
        return new AuthRequestBodySizeLimitFilter(
                new ObjectMapper(), AUTH_BODY_LIMIT, PASSKEY_BODY_LIMIT);
    }

    @Test void paymentOperatorRetryIsBoundedBeforeParsingEvenForChunkedBodies() throws Exception {
        String path = "/api/v1/admin/payments/recovery/SETTLEMENT/fixture/retry";
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();
        filter().doFilter(new ChunkedMockHttpServletRequest(path, new byte[8193]), response, chain);
        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(chain.getRequest()).isNull();
        byte[] body = "{\"expectedVersion\":2,\"reason\":\"Repair completed\"}".getBytes(StandardCharsets.UTF_8);
        var accepted = new MockFilterChain();
        filter().doFilter(new ChunkedMockHttpServletRequest(path, body), new MockHttpServletResponse(), accepted);
        assertThat(accepted.getRequest().getInputStream().readAllBytes()).containsExactly(body);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/agent/conversations/fixture/delegated-action-proposals", "/agent/conversations/fixture/delegated-action-drafts",
            "/farms/fixture/delegated-proposals/fixture/withdraw"})
    void delegatedBodiesAreBoundedBeforeParsingEvenWhenChunkedAndPreservedAtLimit(String path) throws Exception {
        var rejected = new MockHttpServletResponse(); var blocked = new MockFilterChain();
        filter().doFilter(new ChunkedMockHttpServletRequest("/api/v1" + path, new byte[8193]), rejected, blocked);
        assertThat(rejected.getStatus()).isEqualTo(413); assertThat(blocked.getRequest()).isNull();
        byte[] body = new byte[8192]; body[0] = '{'; body[8191] = '}';
        var accepted = new MockHttpServletResponse(); var passed = new MockFilterChain();
        filter().doFilter(new ChunkedMockHttpServletRequest("/api/v1" + path, body), accepted, passed);
        assertThat(accepted.getStatus()).isEqualTo(200); assertThat(passed.getRequest().getInputStream().readAllBytes()).containsExactly(body);
    }

    @Test
    void rejectsOversizedLoginBodyBeforeMvcCanParseIt() throws Exception {
        var request = request("/api/v1/auth/login", new byte[AUTH_BODY_LIMIT + 1]);
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();

        filter().doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(new ObjectMapper().readTree(response.getContentAsString(StandardCharsets.UTF_8))
                .path("code").asText()).isEqualTo("REQUEST_TOO_LARGE");
        assertThat(chain.getRequest()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/auth/email/verification/preview", "/auth/email/verification/confirm", "/auth/email/verification/resend",
            "/auth/worker-invitations/accept"})
    void rejectsOversizedEmailOnboardingBodiesEvenWithUnknownLength(String path) throws Exception {
        var request = new ChunkedMockHttpServletRequest("/api/v1" + path,
                new byte[AUTH_BODY_LIMIT + 1]);
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();

        filter().doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(new ObjectMapper().readTree(response.getContentAsString()).path("code").asText())
                .isEqualTo("REQUEST_TOO_LARGE");
        assertThat(chain.getRequest()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/auth/email/verification/preview", "/auth/email/verification/confirm", "/auth/email/verification/resend",
            "/auth/worker-invitations/accept"})
    void preservesValidEmailOnboardingBodiesForMvc(String path) throws Exception {
        byte[] body = "{\"token\":\"example\"}".getBytes(StandardCharsets.UTF_8);
        var request = request("/api/v1" + path, body);
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();

        filter().doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(chain.getRequest().getInputStream().readAllBytes()).containsExactly(body);
    }

    @Test
    void rejectsOversizedChunkedLoginBodyEvenWithoutContentLength() throws Exception {
        var request = new ChunkedMockHttpServletRequest("/api/v1/auth/login",
                new byte[AUTH_BODY_LIMIT + 1]);
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();

        filter().doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(chain.getRequest()).isNull();
    }

    @Test
    void acceptsBodyAtTheConfiguredLimitAndPreservesItForMvc() throws Exception {
        byte[] body = new byte[AUTH_BODY_LIMIT];
        body[0] = '{';
        body[body.length - 1] = '}';
        var request = request("/api/v1/auth/login", body);
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();

        filter().doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(chain.getRequest().getInputStream().readAllBytes()).containsExactly(body);
    }

    @Test
    void allowsPasskeyVerificationPayloadsLargerThanPasswordAuthLimit() throws Exception {
        byte[] body = new byte[AUTH_BODY_LIMIT + 1];
        var request = request("/api/v1/auth/passkey/login-verify", body);
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();

        filter().doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(chain.getRequest()).isNotNull();
    }

    @Test
    void rejectsPasskeyVerificationBodyAboveItsSeparateLimit() throws Exception {
        var request = request("/api/v1/auth/passkey/register-verify",
                new byte[PASSKEY_BODY_LIMIT + 1]);
        var response = new MockHttpServletResponse();
        FilterChain chain = new MockFilterChain();

        filter().doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(((MockFilterChain) chain).getRequest()).isNull();
    }

    @Test
    void leavesDiagnosisImageRequestsOnTheirExistingLargerLimit() throws Exception {
        var request = request("/api/v1/diagnoses/previews", new byte[AUTH_BODY_LIMIT + 1]);
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();

        filter().doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(chain.getRequest()).isNotNull();
    }

    private MockHttpServletRequest request(String uri, byte[] body) {
        var request = new MockHttpServletRequest("POST", uri);
        request.setContextPath("/api/v1");
        request.setContent(body);
        return request;
    }

    private static final class ChunkedMockHttpServletRequest extends MockHttpServletRequest {
        private ChunkedMockHttpServletRequest(String uri, byte[] body) {
            super("POST", uri);
            setContextPath("/api/v1");
            setContent(body);
        }

        @Override
        public int getContentLength() {
            return -1;
        }

        @Override
        public long getContentLengthLong() {
            return -1;
        }
    }
}
