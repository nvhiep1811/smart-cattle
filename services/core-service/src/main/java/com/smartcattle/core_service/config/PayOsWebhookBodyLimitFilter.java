package com.smartcattle.core_service.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UriUtils;

/** Bounds public payOS webhook input before Spring MVC parses it as JSON. */
@Component
public class PayOsWebhookBodyLimitFilter extends OncePerRequestFilter {
    private static final String WEBHOOK_PATH = "/webhooks/payos";
    private static final int READ_BUFFER_SIZE = 4096;

    private final int maxBodyBytes;

    public PayOsWebhookBodyLimitFilter(
            @Value("${app.payos.webhook.max-body-bytes:65536}") int maxBodyBytes) {
        if (maxBodyBytes <= 0) {
            throw new IllegalArgumentException("payOS webhook body limit must be positive");
        }
        this.maxBodyBytes = maxBodyBytes;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        if (!isPayOsWebhook(request)) {
            filterChain.doFilter(request, response);
            return;
        }

        long contentLength = request.getContentLengthLong();
        if (contentLength > maxBodyBytes) {
            reject(response);
            return;
        }

        byte[] body = readBounded(request.getInputStream());
        if (body == null) {
            reject(response);
            return;
        }
        filterChain.doFilter(new CachedBodyRequest(request, body), response);
    }

    private boolean isPayOsWebhook(HttpServletRequest request) {
        return "POST".equalsIgnoreCase(request.getMethod())
                && WEBHOOK_PATH.equals(requestPath(request));
    }

    private String requestPath(HttpServletRequest request) {
        String requestUri = Objects.requireNonNullElse(request.getRequestURI(), "");
        String contextPath = Objects.requireNonNullElse(request.getContextPath(), "");
        String path = requestUri.startsWith(contextPath) ? requestUri.substring(contextPath.length()) : requestUri;
        return UriUtils.decode(path, StandardCharsets.UTF_8);
    }

    private byte[] readBounded(ServletInputStream input) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream(Math.min(maxBodyBytes, READ_BUFFER_SIZE));
        byte[] buffer = new byte[READ_BUFFER_SIZE];
        int total = 0;
        int read;
        while ((read = input.read(buffer)) != -1) {
            total += read;
            if (total > maxBodyBytes) {
                return null;
            }
            body.write(buffer, 0, read);
        }
        return body.toByteArray();
    }

    private void reject(HttpServletResponse response) {
        response.resetBuffer();
        response.setStatus(HttpStatus.CONTENT_TOO_LARGE.value());
        response.setContentLength(0);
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
                    throw new UnsupportedOperationException("Async read listener is not supported");
                }
            };
        }
    }
}
