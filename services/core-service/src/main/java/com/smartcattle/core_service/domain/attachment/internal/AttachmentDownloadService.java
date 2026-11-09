package com.smartcattle.core_service.domain.attachment.internal;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.integration.attachment.AttachmentObjectStorage;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Does not retain the authorization transaction while fetching or streaming a private object. */
@Service
public class AttachmentDownloadService {
    private final AttachmentReadService reads;
    private final AttachmentObjectStorage storage;
    private final AttachmentDownloadSlots slots;
    private final Duration timeout;

    AttachmentDownloadService(AttachmentReadService reads,AttachmentObjectStorage storage,AttachmentDownloadSlots slots,
            @Value("${app.attachments.download-deadline:PT120S}") Duration timeout) {
        if(timeout==null || timeout.isNegative() || timeout.isZero() || timeout.compareTo(Duration.ofSeconds(120))>0) {
            throw new IllegalArgumentException("Attachment download deadline must be positive and at most 120s");
        }
        this.reads=reads;this.storage=storage;this.slots=slots;this.timeout=timeout;
    }
    public void download(Caller caller,UUID id,HttpServletResponse response) throws IOException {
        var file=reads.content(caller,id);
        if(TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Download cannot hold a DB transaction");
        try(var permit=slots.acquire(caller.userId())) {
            storage.requireAvailable();
            try(var transfer=new AttachmentDownloadScope(timeout)) {
                var input=transfer.attach(storage.open(file.farm(),file.attachment(),file.attempt()));
                byte[] buffer=new byte[8192];
                // Fail before binary headers on an unavailable/truncated initial read.
                int read=input.read(buffer,0,(int)Math.min(buffer.length,file.bytes()));
                if(read<=0) throw new IOException("Attachment object is unavailable");
                reads.recheck(caller,file);
                transfer.verify();permit.verify();
                response.setContentType(file.mediaType());
                response.setHeader(HttpHeaders.CACHE_CONTROL,"no-store");
                response.setHeader("X-Content-Type-Options","nosniff");
                response.setHeader(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment()
                        .filename(safeName(file.fileName()),StandardCharsets.UTF_8).build().toString());
                response.setContentLengthLong(file.bytes());
                var output=response.getOutputStream(); long total=0;
                while(read!=-1) {
                    permit.verify();
                    transfer.verify();
                    if(total+read>file.bytes()) throw new IOException("Attachment transfer exceeded bounds");
                    output.write(buffer,0,read);total+=read;
                    if(total==file.bytes()) break; // Never stream bytes beyond verified content length.
                    read=input.read(buffer,0,(int)Math.min(buffer.length,file.bytes()-total));
                }
                if(total!=file.bytes()) throw new IOException("Attachment object is incomplete");
                output.flush();
                transfer.verify();permit.verify();
            }
        } catch(IOException | RuntimeException unavailable) {
            if(response.isCommitted()) throw new IOException("Attachment transfer interrupted"); // No JSON appended to binary.
            // Keep CORS/security headers set upstream; remove only binary framing before JSON errors.
            response.resetBuffer();
            response.setHeader(HttpHeaders.CONTENT_LENGTH,null);
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION,null);
            if(unavailable instanceof AppException app) throw app;
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE,"Attachment download unavailable");
        }
    }
    private String safeName(String value) {
        if(value==null) return "attachment";
        String name=value.replaceAll("[\\p{Cc}\\p{Cf}\\\\/:\"]","_");
        return name.isBlank()?"attachment":name.substring(0,Math.min(name.length(),180));
    }
}
