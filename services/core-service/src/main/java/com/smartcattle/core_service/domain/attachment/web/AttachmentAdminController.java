package com.smartcattle.core_service.domain.attachment.web;

import com.smartcattle.core_service.domain.attachment.api.AttachmentLinks;

import com.smartcattle.core_service.domain.attachment.internal.AttachmentDownloadService;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentIntentService;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentReadService;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentUploadService;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.IntentRequest;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.Metadata;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.AccessChannel;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/admin/attachments")
@PreAuthorize("hasRole('SUPER_ADMIN')")
@RequiredArgsConstructor
public class AttachmentAdminController {
    private final AttachmentIntentService intents;
    private final AttachmentReadService reads;
    private final AttachmentUploadService uploads;
    private final AttachmentDownloadService downloads;
    private final AttachmentHttpRateLimiter limits;
    @PostMapping("/uploads")
    public ResponseEntity<ApiResponse<Metadata>> create(@RequestHeader(value="Idempotency-Key",required=false) String key,@RequestBody IntentRequest body,HttpServletRequest request) {
        var caller=AttachmentHttpSupport.caller(null,AccessChannel.ADMIN);limits.check(caller,request,"create",20);
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success("Attachment intent created",AttachmentLinks.paths(caller,intents.create(caller,key,AttachmentHttpSupport.intent(body)))));
    }
    @PutMapping("/{id}/content")
    public ResponseEntity<ApiResponse<Metadata>> upload(@PathVariable UUID id,HttpServletRequest request) throws IOException {
        var caller=AttachmentHttpSupport.caller(null,AccessChannel.ADMIN);limits.check(caller,request,"upload",10);
        var result=uploads.upload(caller,id,AttachmentHttpSupport.mediaType(request.getContentType()),request.getInputStream());
        return ResponseEntity.status(result.replay()?HttpStatus.OK:HttpStatus.ACCEPTED)
                .body(ApiResponse.success("Attachment upload recorded",AttachmentLinks.paths(caller,result.attachment())));
    }
    @GetMapping("/{id}")
    public ApiResponse<Metadata> get(@PathVariable UUID id,HttpServletRequest request) {
        var caller=AttachmentHttpSupport.caller(null,AccessChannel.ADMIN);limits.check(caller,request,"status",120);
        return ApiResponse.success("Attachment status",reads.describe(caller,id));
    }
    @DeleteMapping("/{id}")
    public ApiResponse<Metadata> cancel(@PathVariable UUID id,HttpServletRequest request) {
        var caller=AttachmentHttpSupport.caller(null,AccessChannel.ADMIN);limits.check(caller,request,"create",20);
        return ApiResponse.success("Attachment cancellation recorded",AttachmentLinks.paths(caller,intents.cancel(caller,id)));
    }
    @GetMapping("/{id}/content")
    public void download(@PathVariable UUID id,HttpServletRequest request,HttpServletResponse response) throws IOException {
        var caller=AttachmentHttpSupport.caller(null,AccessChannel.ADMIN);limits.check(caller,request,"download",60);
        try { downloads.download(caller,id,response); }
        catch(IOException interrupted) { if(!response.isCommitted()) throw interrupted; }
    }
}
