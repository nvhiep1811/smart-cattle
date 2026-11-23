package com.smartcattle.core_service.domain.diagnosis.image;

import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisImageStorage;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.image.ThumbnailCache;
import com.smartcattle.core_service.common.image.Thumbnails;
import com.smartcattle.core_service.common.exception.ErrorCode;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class DiagnosisImageDownloadService {
    private static final long MAX_BYTES=10L*1024*1024;
    private static final byte[] PNG={(byte)0x89,80,78,71,13,10,26,10};
    private final DiagnosisImageReadService reads;
    private final DiagnosisImageStorage storage;
    private final DiagnosisDownloadSlots slots;
    private final ThumbnailCache thumbnails;
    public DiagnosisImageDownloadService(DiagnosisImageReadService reads,DiagnosisImageStorage storage,DiagnosisDownloadSlots slots,
            ThumbnailCache thumbnails) {
        this.reads=reads;this.storage=storage;this.slots=slots;this.thumbnails=thumbnails;
    }

    /**
     * The scan's photo shrunk to a long edge (Thumbnails.EDGES), for lists and piles of photos: access is checked as for
     * the photo, which is read the same guarded way the first time (one download slot, a bounded transfer, its headers
     * and signature checked); the thumbnail is then kept in memory, keyed by the stored object (named by its digest),
     * and access is checked again before it is sent, never stored by the browser. A photo it cannot shrink goes as it is.
     */
    public void thumbnail(UUID farm,UUID id,int edge,HttpServletResponse response) throws IOException {
        if(!Thumbnails.EDGES.contains(edge)) throw new AppException(ErrorCode.INVALID_INPUT,"Thumbnail edge is 160 or 480");
        var target=reads.authorize(farm,id);
        if(TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Download cannot hold a DB transaction");
        String key=target.objectKey()+"@"+edge;
        byte[] body=thumbnails.get(key);
        String type="image/jpeg";
        if(body==null) {
            byte[] whole;
            try(var permit=slots.acquire(target.actorId());var transfer=new DiagnosisDownloadScope(Duration.ofSeconds(30))) {
                var file=storage.openPermanent(farm,id,target.objectKey(),transfer.remaining());
                if(file==null || file.stream()==null) throw new IOException("Image unavailable");
                if(!file.mediaType().equals(target.mediaType()) || !("image/png".equals(file.mediaType()) || "image/jpeg".equals(file.mediaType()))
                    || file.size()<=0 || file.size()>MAX_BYTES) throw new IOException("Invalid image headers");
                whole=transfer.attach(file.stream()).readNBytes((int)file.size());
                if(whole.length!=file.size()) throw new IOException("Image truncated");
                boolean valid="image/png".equals(file.mediaType()) ? whole.length>=8 && Arrays.equals(Arrays.copyOf(whole,8),PNG)
                    : whole.length>=3 && whole[0]==(byte)0xff && whole[1]==(byte)0xd8 && whole[2]==(byte)0xff;
                if(!valid) throw new IOException("Invalid image signature");
                transfer.verify();permit.verify();
                type=file.mediaType();
            } catch(IOException | RuntimeException unavailable) {
                if(unavailable instanceof AppException app) throw app;
                throw new AppException(ErrorCode.SERVICE_UNAVAILABLE,"Diagnosis image unavailable");
            }
            body=Thumbnails.jpeg(whole,edge);
            if(body!=null) {thumbnails.put(key,body);type="image/jpeg";}
            else body=whole;
        }
        reads.recheck(target);
        response.setContentType(type);response.setContentLengthLong(body.length);
        response.setHeader(HttpHeaders.CACHE_CONTROL,"no-store");response.setHeader("X-Content-Type-Options","nosniff");
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.builder("inline")
            .filename("diagnosis-"+id+"-"+edge+("image/png".equals(type)?".png":".jpg")).build().toString());
        response.getOutputStream().write(body);
    }
    public void download(UUID farm,UUID id,boolean download,HttpServletResponse response) throws IOException {
        var target=reads.authorize(farm,id);
        if(TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Download cannot hold a DB transaction");
        try(var permit=slots.acquire(target.actorId());var transfer=new DiagnosisDownloadScope(Duration.ofSeconds(30))) {
            var file=storage.openPermanent(farm,id,target.objectKey(),transfer.remaining());
            if(file==null || file.stream()==null) throw new IOException("Image unavailable");
            var input=transfer.attach(file.stream());
            if(!file.mediaType().equals(target.mediaType()) || !("image/png".equals(file.mediaType()) || "image/jpeg".equals(file.mediaType()))
                || file.size()<=0 || file.size()>MAX_BYTES) throw new IOException("Invalid image headers");
            byte[] prefix=input.readNBytes((int)Math.min(8,file.size()));
            boolean valid="image/png".equals(file.mediaType()) ? Arrays.equals(prefix,PNG)
                : prefix.length>=3 && prefix[0]==(byte)0xff && prefix[1]==(byte)0xd8 && prefix[2]==(byte)0xff;
            if(!valid) throw new IOException("Invalid image signature");
            reads.recheck(target);transfer.verify();permit.verify();
            response.setContentType(file.mediaType());response.setContentLengthLong(file.size());
            response.setHeader(HttpHeaders.CACHE_CONTROL,"no-store");response.setHeader("X-Content-Type-Options","nosniff");
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.builder(download?"attachment":"inline")
                .filename("diagnosis-"+id+("image/png".equals(file.mediaType())?".png":".jpg")).build().toString());
            var output=transfer.attachOutput(response.getOutputStream());
            output.write(prefix);long total=prefix.length;byte[] buffer=new byte[8192];
            while(total<file.size()) {
                transfer.verify();permit.verify();
                int count=input.read(buffer,0,(int)Math.min(buffer.length,file.size()-total));
                if(count<0) throw new IOException("Image truncated");
                if(count==0) continue;
                transfer.verify();permit.verify();output.write(buffer,0,count);total+=count;
            }
            if(input.read()!=-1) throw new IOException("Image exceeded declared length");
            transfer.verify();permit.verify();output.flush();
        } catch(IOException | RuntimeException unavailable) {
            if(response.isCommitted()) throw new IOException("Diagnosis image transfer interrupted");
            // resetBuffer alone retains servlet framing (including its internal content-length field).
            var headers=new LinkedHashMap<String,List<String>>();
            for(String name:response.getHeaderNames()) {
                if(!name.equalsIgnoreCase(HttpHeaders.CONTENT_LENGTH) && !name.equalsIgnoreCase(HttpHeaders.CONTENT_DISPOSITION)
                    && !name.equalsIgnoreCase(HttpHeaders.CONTENT_TYPE)) headers.put(name,List.copyOf(response.getHeaders(name)));
            }
            response.reset();
            headers.forEach((name,values) -> values.forEach(value -> response.addHeader(name,value)));
            if(unavailable instanceof AppException app) throw app;
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE,"Diagnosis image unavailable");
        }
    }
}
