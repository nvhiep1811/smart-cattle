package com.smartcattle.core_service.domain.diagnosis.image;

import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisImageStorage;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class DiagnosisImageDownloadServiceTest {
    private static final byte[] PNG={(byte)0x89,80,78,71,13,10,26,10,1};
    private final UUID farm=UUID.randomUUID(),id=UUID.randomUUID(),actor=UUID.randomUUID();
    private final DiagnosisImageReadService reads=mock(DiagnosisImageReadService.class);
    private final DiagnosisImageStorage storage=mock(DiagnosisImageStorage.class);
    private final DiagnosisDownloadSlots slots=mock(DiagnosisDownloadSlots.class);
    private final DiagnosisDownloadSlots.Permit permit=mock(DiagnosisDownloadSlots.Permit.class);
    private final DiagnosisImageReadService.ReadTarget target=new DiagnosisImageReadService.ReadTarget(actor,farm,id,"key","image/png",0L,0L);
    private final DiagnosisImageDownloadService service=new DiagnosisImageDownloadService(reads,storage,slots,new com.smartcattle.core_service.common.image.ThumbnailCache(1024));
    @BeforeEach void grant() {when(reads.authorize(farm,id)).thenReturn(target);when(slots.acquire(actor)).thenReturn(permit);}
    @Test void inlineAndDownloadSendOnlyVerifiedImageAndCloseStream() throws Exception {
        for(boolean download:new boolean[]{false,true}) {
            AtomicBoolean closed=new AtomicBoolean();
            InputStream stream=new ByteArrayInputStream(PNG) {public void close(){closed.set(true);}};
            when(storage.openPermanent(eq(farm),eq(id),eq("key"),any())).thenReturn(new DiagnosisImageStorage.OpenedImage(stream,"image/png",PNG.length));
            var response=new MockHttpServletResponse();service.download(farm,id,download,response);
            assertThat(response.getContentAsByteArray()).containsExactly(PNG);
            assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
            assertThat(response.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
            assertThat(response.getHeader("Content-Disposition")).startsWith(download?"attachment":"inline");
            assertThat(closed).isTrue();verify(reads,atLeastOnce()).recheck(target);
        }
        verify(permit,times(2)).close();
    }
    @Test void invalidHeadersMagicTruncatedAndOversizedStreamNeverBecomeSuccessfulImage() {
        for(var file:new DiagnosisImageStorage.OpenedImage[]{
            new DiagnosisImageStorage.OpenedImage(new ByteArrayInputStream(PNG),"text/html",9),
            new DiagnosisImageStorage.OpenedImage(new ByteArrayInputStream(PNG),"image/png",0),
            new DiagnosisImageStorage.OpenedImage(new ByteArrayInputStream(PNG),"image/png",10485761),
            new DiagnosisImageStorage.OpenedImage(new ByteArrayInputStream(new byte[9]),"image/png",9),
            new DiagnosisImageStorage.OpenedImage(new ByteArrayInputStream(PNG),"image/png",10),
            new DiagnosisImageStorage.OpenedImage(new ByteArrayInputStream(PNG),"image/png",8)}) {
            when(storage.openPermanent(eq(farm),eq(id),eq("key"),any())).thenReturn(file);
            var response=new MockHttpServletResponse();response.setHeader("Access-Control-Allow-Origin","https://ui.example.test");
            assertThatThrownBy(() -> service.download(farm,id,false,response)).isInstanceOf(AppException.class);
            assertThat(response.getContentAsByteArray()).isEmpty();
            assertThat(response.getHeader("Content-Length")).isNull();
            assertThat(response.getHeader("Content-Disposition")).isNull();
            assertThat(response.getHeader("Access-Control-Allow-Origin")).isEqualTo("https://ui.example.test");
        }
        verify(permit,times(6)).close();
    }
    @Test void freshDenialBeforeBytesAbortsAndReturnsNoBinaryHeaders() {
        AtomicBoolean closed=new AtomicBoolean();
        when(storage.openPermanent(eq(farm),eq(id),eq("key"),any())).thenReturn(new DiagnosisImageStorage.OpenedImage(
            new ByteArrayInputStream(PNG){public void close(){closed.set(true);}},"image/png",PNG.length));
        doThrow(new AppException(ErrorCode.FORBIDDEN)).when(reads).recheck(target);
        var response=new MockHttpServletResponse();
        assertThatThrownBy(() -> service.download(farm,id,false,response)).isInstanceOfSatisfying(AppException.class,
            ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        assertThat(response.getContentAsByteArray()).isEmpty();assertThat(closed).isTrue();verify(permit).close();
    }
    @Test void disconnectedOutputDoesNotAppendJsonAndClosesResources() throws Exception {
        AtomicBoolean closed=new AtomicBoolean();
        when(storage.openPermanent(eq(farm),eq(id),eq("key"),any())).thenReturn(new DiagnosisImageStorage.OpenedImage(
            new ByteArrayInputStream(PNG){public void close(){closed.set(true);}},"image/png",PNG.length));
        var response=spy(new MockHttpServletResponse());
        response.getOutputStream();
        response.flushBuffer();
        doThrow(new IOException("Disconnected")).when(response).getOutputStream();
        assertThatThrownBy(() -> service.download(farm,id,false,response)).isInstanceOf(IOException.class)
            .hasMessage("Diagnosis image transfer interrupted");
        assertThat(closed).isTrue();verify(permit).close();assertThat(response.getContentAsByteArray()).isEmpty();
    }
}
