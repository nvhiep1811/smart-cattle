package com.smartcattle.core_service.config;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.exception.AppException;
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
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import lombok.RequiredArgsConstructor;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UriUtils;
import tools.jackson.databind.ObjectMapper;

@Component @RequiredArgsConstructor @Order(Ordered.HIGHEST_PRECEDENCE+22)
public class FarmAiRequestBoundaryFilter extends OncePerRequestFilter {
    private final ObjectMapper json;
    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
        try {
            String path = UriUtils.decode(request.getRequestURI().substring(request.getContextPath().length()), StandardCharsets.UTF_8);
            boolean credentialRoute = path.matches("/farms/[^/]+/(ai-settings|ai-provider-keys/[^/]+)");
            if (credentialRoute) { response.setHeader("Cache-Control", "no-store"); response.setHeader("Referrer-Policy", "no-referrer"); }
            boolean mutation = ("PUT".equals(request.getMethod()) || "DELETE".equals(request.getMethod()))
                    && credentialRoute;
            if (!mutation) { chain.doFilter(request, response); return; }
            if (!request.isSecure()) throw new AppException(ErrorCode.INVALID_INPUT);
            String declared = request.getHeader("Content-Length");
            if (declared != null && (!declared.matches("[0-9]{1,19}") || Long.parseLong(declared) > 8192))
                throw new AppException(declared.matches("[0-9]{1,19}") ? ErrorCode.REQUEST_TOO_LARGE : ErrorCode.INVALID_INPUT);
            byte[] body = request.getInputStream().readNBytes(8193);
            if (request.getContentLengthLong() > 8192 || body.length > 8192) throw new AppException(ErrorCode.REQUEST_TOO_LARGE);
            chain.doFilter(new BodyRequest(request, body), response);
        } catch (AppException failure) { reject(response, failure.getErrorCode()); }
        catch (IllegalArgumentException invalid) { reject(response, ErrorCode.INVALID_INPUT); }
    }
    private void reject(HttpServletResponse response, ErrorCode code) throws IOException {
        if (response.isCommitted()) throw new AppException(code);
        response.resetBuffer(); response.setStatus(code.getHttpStatus().value());
        response.setContentType("application/json"); response.setCharacterEncoding("UTF-8");
        json.writeValue(response.getOutputStream(), ApiResponse.error(code));
    }
    private static final class BodyRequest extends HttpServletRequestWrapper {
        private final byte[] body;
        private BodyRequest(HttpServletRequest request, byte[] body) { super(request); this.body = body; }
        @Override public ServletInputStream getInputStream() {
            var input = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override public int read() { return input.read(); }
                @Override public int read(byte[] bytes, int off, int len) { return input.read(bytes, off, len); }
                @Override public boolean isFinished() { return input.available() == 0; }
                @Override public boolean isReady() { return true; }
                @Override public void setReadListener(ReadListener listener) { throw new IllegalStateException("Bounded blocking request"); }
            };
        }
        @Override public BufferedReader getReader() { return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8)); }
    }
}
