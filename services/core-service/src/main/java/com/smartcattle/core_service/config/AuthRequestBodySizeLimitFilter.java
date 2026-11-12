package com.smartcattle.core_service.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.exception.ErrorCode;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UriUtils;

/** Rejects oversized authentication, onboarding, proposal, clinical and communication bodies before MVC parsing. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class AuthRequestBodySizeLimitFilter extends OncePerRequestFilter {
    private static final int READ_BUFFER_SIZE = 4096;
    private static final int CLINICAL_BODY_MAX_BYTES = 64 * 1024;
    // Fits 10,000 fully JSON-escaped characters plus maximum title, targets and attachment metadata.
    private static final int COMMUNICATION_BODY_MAX_BYTES = 64 * 1024;
    private static final Set<String> SMALL_JSON_PATHS = Set.of(
            "/onboarding/farms",
            "/farms",
            "/auth/login",
            "/auth/refresh",
            "/auth/logout",
            "/auth/logout-all",
            "/auth/change-password",
            "/auth/forgot-password",
            "/auth/reset-password",
            "/auth/registrations",
            "/auth/registrations/verify",
            "/auth/registrations/resend",
            "/auth/email/verification/confirm",
            "/auth/email/verification/resend",
            "/auth/worker-invitations/accept",
            "/account/worker-invitations/accept",
            "/auth/worker-activations/preview",
            "/auth/worker-activations/accept",
            "/auth/passkey/reauthenticate",
            "/auth/passkey/register-options",
            "/auth/passkey/login-options");
    private static final Set<String> PASSKEY_VERIFICATION_PATHS = Set.of(
            "/auth/passkey/register-verify",
            "/auth/passkey/login-verify");

    private final ObjectMapper objectMapper;
    private final int authBodyMaxBytes;
    private final int passkeyVerificationMaxBytes;

    public AuthRequestBodySizeLimitFilter(
            ObjectMapper objectMapper,
            @Value("${app.security.request-body.auth-max-bytes:16384}") int authBodyMaxBytes,
            @Value("${app.security.request-body.passkey-verification-max-bytes:1048576}")
                    int passkeyVerificationMaxBytes) {
        if (authBodyMaxBytes <= 0 || passkeyVerificationMaxBytes <= 0) {
            throw new IllegalArgumentException("Request body limits must be positive");
        }
        this.objectMapper = objectMapper;
        this.authBodyMaxBytes = authBodyMaxBytes;
        this.passkeyVerificationMaxBytes = passkeyVerificationMaxBytes;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        boolean post = "POST".equalsIgnoreCase(request.getMethod());
        boolean patch = "PATCH".equalsIgnoreCase(request.getMethod());
        boolean putOrDelete = "PUT".equalsIgnoreCase(request.getMethod()) || "DELETE".equalsIgnoreCase(request.getMethod());
        if (!post && !patch && !putOrDelete) {
            filterChain.doFilter(request, response);
            return;
        }

        String path = requestPath(request);
        boolean installation = path.matches("/notification-installations/[^/]+(/secret-rotations)?");
        int maxBodyBytes = installation ? Math.min(authBodyMaxBytes, 16384) : putOrDelete ? 0 : patch
                ? (path.matches("/farms/[^/]+/setup") ? authBodyMaxBytes
                   : path.matches("/agent/conversations/[^/]+/title") ? 8192
                   : path.matches("/admin/support-tickets/[^/]+/(status|assignment|classification)")
                        ? COMMUNICATION_BODY_MAX_BYTES : 0)
                : maxBodyBytesFor(path);
        if (maxBodyBytes == 0) {
            filterChain.doFilter(request, response);
            return;
        }

        if (request.getContentLengthLong() > maxBodyBytes) {
            reject(response);
            return;
        }

        byte[] body = readBounded(request.getInputStream(), maxBodyBytes);
        if (body == null) {
            reject(response);
            return;
        }
        filterChain.doFilter(new CachedBodyRequest(request, body), response);
    }

    private int maxBodyBytesFor(String path) {
        if (path.matches("/farms/[^/]+/subscription/orders/[^/]+/payment-resolution")
                || path.matches("/admin/payments/resolutions/[^/]+/[^/]+/(confirm|refund-record)")) {
            return Math.min(authBodyMaxBytes, 16384);
        }
        if (path.matches("/farms/[^/]+/(worker-invitations|subscription/upgrade-quotes(/[^/]+/(accept|checkout))?)")) return authBodyMaxBytes;
        if (path.equals("/farm-chat/conversations") || path.equals("/support-conversations")
                || path.equals("/support-tickets")
                || path.matches("/farm-chat/conversations/[^/]+/messages")
                || path.matches("/(admin/)?support-conversations/[^/]+/messages")
                || path.matches("/support-tickets/[^/]+/(messages|accept|reopen)")
                || path.matches("/admin/support-tickets/[^/]+/messages")) return COMMUNICATION_BODY_MAX_BYTES;
        if (path.matches("/(care|health|treatment|vaccination)-records/[^/]+/(corrections|void)")
                || path.matches("/treatment-records/[^/]+/complete")) return CLINICAL_BODY_MAX_BYTES;
        if (path.matches("/agent/conversations/[^/]+/delegated-action-(proposals|drafts)")
                || path.matches("/farms/[^/]+/delegated-proposals/[^/]+/withdraw")
                || path.matches("/admin/payments/recovery/[^/]+/[^/]+/retry")) return 8192;
        if (PASSKEY_VERIFICATION_PATHS.contains(path)) {
            return passkeyVerificationMaxBytes;
        }
        return SMALL_JSON_PATHS.contains(path) ? authBodyMaxBytes : 0;
    }

    private String requestPath(HttpServletRequest request) {
        String requestUri = Objects.requireNonNullElse(request.getRequestURI(), "");
        String contextPath = Objects.requireNonNullElse(request.getContextPath(), "");
        String path = requestUri.startsWith(contextPath)
                ? requestUri.substring(contextPath.length())
                : requestUri;
        return UriUtils.decode(path, StandardCharsets.UTF_8);
    }

    private byte[] readBounded(ServletInputStream input, int maxBodyBytes) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream(Math.min(maxBodyBytes, READ_BUFFER_SIZE));
        byte[] buffer = new byte[READ_BUFFER_SIZE];
        int total = 0;
        while (true) {
            int bytesToRead = Math.min(buffer.length, maxBodyBytes - total + 1);
            int read = input.read(buffer, 0, bytesToRead);
            if (read == -1) {
                return body.toByteArray();
            }
            if (read == 0) {
                continue;
            }
            if (total + read > maxBodyBytes) {
                return null;
            }
            body.write(buffer, 0, read);
            total += read;
        }
    }

    private void reject(HttpServletResponse response) throws IOException {
        response.resetBuffer();
        response.setStatus(HttpStatus.CONTENT_TOO_LARGE.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(response.getOutputStream(), ApiResponse.error(ErrorCode.REQUEST_TOO_LARGE));
    }

    private static final class CachedBodyRequest extends HttpServletRequestWrapper {
        private final byte[] body;

        private CachedBodyRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public int getContentLength() {
            return body.length;
        }

        @Override
        public long getContentLengthLong() {
            return body.length;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream input = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public int read() {
                    return input.read();
                }

                @Override
                public int read(byte[] buffer, int offset, int length) {
                    return input.read(buffer, offset, length);
                }

                @Override
                public boolean isFinished() {
                    return input.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    if (listener == null) {
                        throw new IllegalArgumentException("ReadListener must not be null");
                    }
                    try {
                        if (!isFinished()) {
                            listener.onDataAvailable();
                        }
                        if (isFinished()) {
                            listener.onAllDataRead();
                        }
                    } catch (IOException exception) {
                        listener.onError(exception);
                    }
                }
            };
        }

        @Override
        public BufferedReader getReader() throws IOException {
            String encoding = getCharacterEncoding();
            Charset charset = encoding == null
                    ? StandardCharsets.ISO_8859_1
                    : Charset.forName(encoding);
            return new BufferedReader(new InputStreamReader(getInputStream(), charset));
        }
    }
}
