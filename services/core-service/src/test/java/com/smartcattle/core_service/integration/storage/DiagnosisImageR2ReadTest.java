package com.smartcattle.core_service.integration.storage;

import com.smartcattle.core_service.config.properties.R2Properties;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisStorageException;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class DiagnosisImageR2ReadTest {
    private final S3Client client=mock(S3Client.class);
    private final CloudflareR2DiagnosisImageStorage storage=new CloudflareR2DiagnosisImageStorage(client,
        new R2Properties("https://account.r2.cloudflarestorage.com","access","secret","images"));
    private final UUID farm=UUID.randomUUID(),id=UUID.randomUUID();
    private String key() {return "farms/"+farm+"/diagnoses/"+id+"/"+"a".repeat(64)+".png";}
    @Test void perGetUsesRemainingDeadlineAndCloseAbortsWithoutDraining() throws Exception {
        ResponseInputStream<GetObjectResponse> stream=mock(ResponseInputStream.class);
        when(stream.response()).thenReturn(GetObjectResponse.builder().contentType("image/png").contentLength(9L).build());
        when(client.getObject(any(GetObjectRequest.class))).thenReturn(stream);
        try(var opened=storage.openPermanent(farm,id,key(),Duration.ofMillis(123))) {assertThat(opened.size()).isEqualTo(9);}
        var request=ArgumentCaptor.forClass(GetObjectRequest.class);verify(client).getObject(request.capture());
        assertThat(request.getValue().overrideConfiguration().orElseThrow().apiCallTimeout()).contains(Duration.ofMillis(123));
        assertThat(request.getValue().overrideConfiguration().orElseThrow().apiCallAttemptTimeout()).contains(Duration.ofMillis(123));
        verify(stream).abort();verify(stream,never()).close();verify(stream,never()).read();
    }
    @Test void scopedKeysAreRejectedBeforeProviderAndBadHeadersAbort() {
        for(String bad:new String[]{key().replace(farm.toString(),UUID.randomUUID().toString()),key().replace(id.toString(),UUID.randomUUID().toString()),
                key().replace("diagnoses","diagnosis-previews"),"https://evil.example/"+key()}) {
            assertThatThrownBy(() -> storage.openPermanent(farm,id,bad,Duration.ofSeconds(1))).isInstanceOf(DiagnosisStorageException.class);
        }
        verifyNoInteractions(client);
        for(GetObjectResponse headers:new GetObjectResponse[]{GetObjectResponse.builder().contentType("image/png").build(),
                GetObjectResponse.builder().contentType("image/png").contentLength(0L).build(),
                GetObjectResponse.builder().contentType("image/png").contentLength(10485761L).build(),
                GetObjectResponse.builder().contentType("image/jpeg").contentLength(9L).build()}) {
            ResponseInputStream<GetObjectResponse> stream=mock(ResponseInputStream.class);
            when(stream.response()).thenReturn(headers);when(client.getObject(any(GetObjectRequest.class))).thenReturn(stream);
            assertThatThrownBy(() -> storage.openPermanent(farm,id,key(),Duration.ofSeconds(1))).isInstanceOf(DiagnosisStorageException.class);
            verify(stream).abort();
        }
    }
}
