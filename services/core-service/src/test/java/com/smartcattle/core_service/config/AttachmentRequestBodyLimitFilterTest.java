package com.smartcattle.core_service.config;

import java.io.OutputStream;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.ObjectMapper;
import static org.assertj.core.api.Assertions.assertThat;

class AttachmentRequestBodyLimitFilterTest {
    private final AttachmentRequestBodyLimitFilter filter=new AttachmentRequestBodyLimitFilter(new ObjectMapper());
    @Test void chunkedOverLimitRejectedBeforeStorage() throws Exception {
        var request=new MockHttpServletRequest("PUT","/api/v1/attachments/00000000-0000-0000-0000-000000000001/content") {
            @Override public long getContentLengthLong() { return -1; }
            @Override public int getContentLength() { return -1; }
        };
        request.setContextPath("/api/v1");
        request.setContent(new byte[10485761]); request.addHeader("Transfer-Encoding","chunked");
        var response=new MockHttpServletResponse(); var reached=new AtomicInteger();
        filter.doFilter(request,response,(req,res)-> {
            try(var input=req.getInputStream()) { input.transferTo(OutputStream.nullOutputStream()); }
            reached.incrementAndGet();
        });
        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(reached).hasValue(0);
    }
    @Test void intentJsonOver16KiBRejected() throws Exception {
        var request=new MockHttpServletRequest("POST","/admin/attachments/uploads");
        request.setContent(" ".repeat(16385).getBytes());
        var response=new MockHttpServletResponse();
        filter.doFilter(request,response,(req,res)->{throw new AssertionError("Oversize reached MVC");});
        assertThat(response.getStatus()).isEqualTo(413);
    }
    @Test void exactBoundaryAndUnrelatedRoutesRemainReadable() throws Exception {
        for(String path:new String[]{"/attachments/uploads","/auth/login"}) {
            var request=new MockHttpServletRequest("POST",path); byte[] bytes=new byte[16384]; request.setContent(bytes);
            var response=new MockHttpServletResponse();
            filter.doFilter(request,response,(req,res)->assertThat(req.getInputStream().readAllBytes()).isEqualTo(bytes));
            assertThat(response.getStatus()).isEqualTo(200);
        }
    }
    @Test void vaccinationJsonIsBoundedBeforeMvcEvenWithoutContentLength() throws Exception {
        for(String path:new String[]{"/vaccination-execution-sessions","/vaccination-execution-sessions/fixture/evidence",
                "/vaccination-execution-sessions/fixture/submissions","/vaccine-lots"}) {
            var request=new MockHttpServletRequest("POST","/api/v1"+path) {
                @Override public long getContentLengthLong() {return -1;}
                @Override public int getContentLength() {return -1;}
            };
            request.setContextPath("/api/v1");request.addHeader("Transfer-Encoding","chunked");request.setContent(new byte[16385]);
            var reached=new AtomicInteger();var response=new MockHttpServletResponse();
            filter.doFilter(request,response,(req,res)->reached.incrementAndGet());
            assertThat(response.getStatus()).as(path).isEqualTo(413);assertThat(reached).hasValue(0);
        }
    }
    @Test void vaccinationJsonAtTheBoundaryRemainsReadable() throws Exception {
        var request=new MockHttpServletRequest("POST","/vaccination-execution-sessions/fixture/evidence");
        request.setContent(new byte[16384]);var response=new MockHttpServletResponse();var reached=new AtomicInteger();
        filter.doFilter(request,response,(req,res)->{assertThat(req.getInputStream().readAllBytes()).hasSize(16384);reached.incrementAndGet();});
        assertThat(response.getStatus()).isEqualTo(200);assertThat(reached).hasValue(1);
    }
}
