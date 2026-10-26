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
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import lombok.RequiredArgsConstructor;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UriUtils;
import tools.jackson.databind.ObjectMapper;

/** Small JSON may be cached; binary is byte-counted as consumed, never cached in RAM. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE+21)
@RequiredArgsConstructor
public class AttachmentRequestBodyLimitFilter extends OncePerRequestFilter {
    private final ObjectMapper json;
    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain) throws ServletException,IOException {
        String path=UriUtils.decode(request.getRequestURI().substring(request.getContextPath().length()),StandardCharsets.UTF_8);
        boolean verification=path.matches("/vaccination-execution-sessions(?:/[^/]+(?:/.*)?)?") || path.matches("/vaccine-lots(?:/[^/]+)?");
        boolean metadata="POST".equals(request.getMethod()) && (verification || path.equals("/attachments/uploads") || path.equals("/admin/attachments/uploads") || path.equals("/attachment-drafts"));
        boolean binary="PUT".equals(request.getMethod()) && path.matches("/(?:admin/)?attachments/[^/]+/content");
        if(!metadata && !binary) { chain.doFilter(request,response);return; }
        long limit=metadata?16384:10485760;
        try {
            if(request.getContentLengthLong()>limit) throw new AppException(ErrorCode.REQUEST_TOO_LARGE);
            String declared=request.getHeader("Content-Length");
            if(declared!=null && (declared.length()>19 || !declared.matches("[0-9]+"))) throw new AppException(ErrorCode.INVALID_INPUT);
            if(declared!=null && Long.parseLong(declared)>limit) throw new AppException(ErrorCode.REQUEST_TOO_LARGE);
            if(metadata) {
                var bytes=new ByteArrayOutputStream(); byte[] buffer=new byte[4096];
                try(var input=request.getInputStream()) {
                    int read;
                    while((read=input.read(buffer,0,Math.min(buffer.length,16385-bytes.size())))!=-1) {
                        bytes.write(buffer,0,read);
                        if(bytes.size()>limit) throw new AppException(ErrorCode.REQUEST_TOO_LARGE);
                    }
                }
                chain.doFilter(new BodyRequest(request,new ByteArrayInputStream(bytes.toByteArray()),limit),response);
            } else chain.doFilter(new BodyRequest(request,request.getInputStream(),limit),response);
        } catch(AppException failure) {
            if(response.isCommitted()) throw failure;
            response.resetBuffer();response.setStatus(failure.getErrorCode().getHttpStatus().value());
            response.setContentType("application/json");response.setCharacterEncoding("UTF-8");
            json.writeValue(response.getOutputStream(),ApiResponse.error(failure.getErrorCode()));
        } catch(NumberFormatException failure) {
            response.setStatus(400);response.setContentType("application/json");
            json.writeValue(response.getOutputStream(),ApiResponse.error(ErrorCode.INVALID_INPUT));
        }
    }
    private static final class BodyRequest extends HttpServletRequestWrapper {
        private final ServletInputStream bounded;
        private BodyRequest(HttpServletRequest original,InputStream input,long maximum) {
            super(original);
            bounded=new ServletInputStream() {
                private long total;
                private boolean finished;
                @Override public int read() throws IOException {
                    byte[] one=new byte[1];int count=read(one,0,1);return count==-1?-1:one[0]&255;
                }
                @Override public int read(byte[] bytes,int offset,int length) throws IOException {
                    if(length==0) return 0;
                    int count=input.read(bytes,offset,(int)Math.min(length,maximum-total+1));
                    if(count==-1) finished=true;
                    else { total+=count;if(total>maximum) throw new AppException(ErrorCode.REQUEST_TOO_LARGE); }
                    return count;
                }
                @Override public boolean isFinished() { return finished; }
                @Override public boolean isReady() { return true; }
                @Override public void setReadListener(ReadListener listener) { throw new IllegalStateException("Attachment body uses bounded blocking I/O"); }
                @Override public void close() throws IOException { input.close(); }
            };
        }
        @Override public ServletInputStream getInputStream() { return bounded; }
        @Override public BufferedReader getReader() { return new BufferedReader(new InputStreamReader(bounded,StandardCharsets.UTF_8)); }
    }
}
