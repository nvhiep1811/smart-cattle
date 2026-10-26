package com.smartcattle.core_service.integration.attachment;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.io.ByteArrayInputStream;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.http.AbortableInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;
import software.amazon.awssdk.services.s3.model.HeadBucketResponse;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class R2AttachmentObjectStorageTest {
    @TempDir Path temp;
    @Test void readinessUsesAuthenticatedReadOnlyBucketRequestWithShortTimeouts() {
        S3Client sdk = mock(S3Client.class);
        when(sdk.headBucket(any(HeadBucketRequest.class))).thenReturn(HeadBucketResponse.builder().build());
        try (var adapter = new R2AttachmentObjectStorage(sdk, "private-fixture")) {
            assertThat(adapter.probeAvailable()).isTrue();
            var request = ArgumentCaptor.forClass(HeadBucketRequest.class);
            verify(sdk).headBucket(request.capture());
            assertThat(request.getValue().bucket()).isEqualTo("private-fixture");
            var configuration = request.getValue().overrideConfiguration().orElseThrow();
            assertThat(configuration.apiCallTimeout()).contains(Duration.ofSeconds(5));
            assertThat(configuration.apiCallAttemptTimeout()).contains(Duration.ofSeconds(5));
        }
    }
    @Test void deniedMissingBucketAndTransportFailureAreNotSuccessfulReadiness() {
        S3Client sdk = mock(S3Client.class);
        try (var adapter = new R2AttachmentObjectStorage(sdk, "private-fixture")) {
            for (int status : new int[]{403, 404, 500}) {
                when(sdk.headBucket(any(HeadBucketRequest.class))).thenThrow(S3Exception.builder().statusCode(status).build());
                assertThat(adapter.probeAvailable()).isFalse();
            }
            when(sdk.headBucket(any(HeadBucketRequest.class))).thenThrow(new IllegalStateException("fixture transport failure"));
            assertThat(adapter.probeAvailable()).isFalse();
        }
    }
    @Test void conditionalPutOnlyToImmutableAttachmentNamespace() throws Exception {
        S3Client sdk = mock(S3Client.class);
        try (var adapter = new R2AttachmentObjectStorage(sdk, "private-fixture")) {
            UUID farm = UUID.randomUUID(), id = UUID.randomUUID(), attempt = UUID.randomUUID();
            Path path = Files.write(temp.resolve("fixture.bin"), new byte[]{1,2,3});
            adapter.put(farm, id, attempt, path, "a".repeat(64));
            var request = ArgumentCaptor.forClass(PutObjectRequest.class);
            var body = ArgumentCaptor.forClass(RequestBody.class);
            verify(sdk).putObject(request.capture(), body.capture());
            assertThat(request.getValue().key()).isEqualTo("farms/" + farm + "/attachments/" + id + "/" + attempt + ".bin");
            assertThat(request.getValue().ifNoneMatch()).isEqualTo("*");
            assertThat(request.getValue().bucket()).isEqualTo("private-fixture");
            assertThat(request.getValue().contentType()).isEqualTo("application/octet-stream");
            assertThat(body.getValue().optionalContentLength()).contains(3L);
        }
    }
    @Test void onlyObjectNotFoundIsAbsence() {
        S3Client sdk = mock(S3Client.class);
        try (var adapter = new R2AttachmentObjectStorage(sdk, "private-fixture")) {
            UUID farm = UUID.randomUUID(), id = UUID.randomUUID(), attempt = UUID.randomUUID();
            when(sdk.headObject(any(HeadObjectRequest.class))).thenThrow(S3Exception.builder().statusCode(404).build());
            assertThat(adapter.head(farm,id,attempt)).isEmpty();
            when(sdk.headObject(any(HeadObjectRequest.class))).thenThrow(S3Exception.builder().statusCode(403).build());
            assertThatThrownBy(() -> adapter.head(farm,id,attempt)).isInstanceOf(RuntimeException.class);
        }
    }
    @Test void deleteIsRestrictedToOneManifestKey() {
        S3Client sdk = mock(S3Client.class);
        try (var adapter = new R2AttachmentObjectStorage(sdk, "private-fixture")) {
            UUID farm = UUID.randomUUID(), id = UUID.randomUUID(), attempt = UUID.randomUUID();
            adapter.delete(farm,id,attempt);
            var request = ArgumentCaptor.forClass(DeleteObjectRequest.class);
            verify(sdk).deleteObject(request.capture());
            assertThat(request.getValue().key()).isEqualTo("farms/" + farm + "/attachments/" + id + "/" + attempt + ".bin");
            assertThatThrownBy(() -> adapter.delete(null,id,attempt)).isInstanceOf(RuntimeException.class);
        }
    }
    @Test void closingReadAbortsSdkResponseRatherThanDrainingBody() throws Exception {
        S3Client sdk=mock(S3Client.class); var aborted=new AtomicBoolean();
        var response=new ResponseInputStream<>(GetObjectResponse.builder().build(),
                AbortableInputStream.create(new ByteArrayInputStream(new byte[]{1,2,3}),() -> aborted.set(true)));
        when(sdk.getObject(any(GetObjectRequest.class))).thenReturn(response);
        try (var adapter = new R2AttachmentObjectStorage(sdk,"private-fixture")) {
            try (var stream=adapter.open(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID())) {
                assertThat(stream.read()).isEqualTo(1);
            }
            assertThat(aborted).isTrue();
        }
    }
}
