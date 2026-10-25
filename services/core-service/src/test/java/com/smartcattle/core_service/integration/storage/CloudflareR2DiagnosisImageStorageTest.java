package com.smartcattle.core_service.integration.storage;

import com.smartcattle.core_service.config.properties.R2Properties;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisStorageException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CopyObjectRequest;
import software.amazon.awssdk.services.s3.model.CopyObjectResponse;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class CloudflareR2DiagnosisImageStorageTest {
    private final S3Client client = mock(S3Client.class);
    private final R2Properties properties = new R2Properties(
            "https://account.r2.cloudflarestorage.com", "access-key", "secret-key", "smartcattle-images");
    private final CloudflareR2DiagnosisImageStorage storage = new CloudflareR2DiagnosisImageStorage(client, properties);

    @AfterEach
    void close() {
        storage.close();
    }

    @Test
    void uploadsAValidatedTemporaryObjectWithItsMediaType() {
        when(client.putObject(any(PutObjectRequest.class),
            any(RequestBody.class))).thenReturn(PutObjectResponse.builder().build());
        String key = "farms/11111111-1111-1111-1111-111111111111/diagnosis-previews/"
                + "22222222-2222-2222-2222-222222222222/" + "a".repeat(64) + ".png";

        var stored = storage.putTemporary(key, new byte[] { 1, 2, 3 }, "image/png");

        assertThat(stored.objectKey()).isEqualTo(key);
        assertThat(stored.mediaType()).isEqualTo("image/png");
        assertThat(stored.size()).isEqualTo(3);
        verify(client).putObject(any(PutObjectRequest.class),
            any(RequestBody.class));
    }

    @Test
    void promotesOnlyFromTemporaryNamespaceAndLeavesTemporaryDeletionToTheDurableCleanupWorker() {
        when(client.copyObject(any(CopyObjectRequest.class)))
            .thenReturn(CopyObjectResponse.builder().build());
        String prefix = "farms/11111111-1111-1111-1111-111111111111/";
        String temp = prefix + "diagnosis-previews/22222222-2222-2222-2222-222222222222/" + "a".repeat(64) + ".png";
        String permanent = prefix + "diagnoses/22222222-2222-2222-2222-222222222222/" + "a".repeat(64) + ".png";

        storage.promoteTemporary(temp, permanent);

        verify(client).copyObject(any(CopyObjectRequest.class));
        verify(client, never()).deleteObject(any(DeleteObjectRequest.class));
    }

    @Test
    void deletesOnlyAValidatedTemporaryImage() {
        when(client.deleteObject(any(DeleteObjectRequest.class)))
            .thenReturn(DeleteObjectResponse.builder().build());
        String key = "farms/11111111-1111-1111-1111-111111111111/diagnosis-previews/"
            + "22222222-2222-2222-2222-222222222222/" + "a".repeat(64) + ".png";

        storage.deleteTemporary(key);

        var request = ArgumentCaptor.forClass(DeleteObjectRequest.class);
        verify(client).deleteObject(request.capture());
        assertThat(request.getValue().bucket()).isEqualTo("smartcattle-images");
        assertThat(request.getValue().key()).isEqualTo(key);
    }

    @Test
    void deletesOnlyAValidatedPermanentDiagnosisImage() {
        when(client.deleteObject(any(DeleteObjectRequest.class)))
            .thenReturn(DeleteObjectResponse.builder().build());
        String key = "farms/11111111-1111-1111-1111-111111111111/diagnoses/"
            + "22222222-2222-2222-2222-222222222222/" + "a".repeat(64) + ".png";

        storage.deletePermanent(key);

        var request = ArgumentCaptor.forClass(DeleteObjectRequest.class);
        verify(client).deleteObject(request.capture());
        assertThat(request.getValue().bucket()).isEqualTo("smartcattle-images");
        assertThat(request.getValue().key()).isEqualTo(key);
    }

    @Test
    void rejectsTemporaryKeyWhenDeletingPermanentImage() {
        String key = "farms/11111111-1111-1111-1111-111111111111/diagnosis-previews/"
            + "22222222-2222-2222-2222-222222222222/" + "a".repeat(64) + ".png";

        assertThatThrownBy(() -> storage.deletePermanent(key))
            .isInstanceOfSatisfying(DiagnosisStorageException.class, error ->
                assertThat(error.reason()).isEqualTo(DiagnosisStorageException.Reason.INVALID_INPUT));

        verifyNoInteractions(client);
    }

    @Test
    void rejectsPermanentImageKeyWhenDeletingTemporaryImage() {
        String key = "farms/11111111-1111-1111-1111-111111111111/diagnoses/"
            + "22222222-2222-2222-2222-222222222222/" + "a".repeat(64) + ".png";

        assertThatThrownBy(() -> storage.deleteTemporary(key))
            .isInstanceOfSatisfying(DiagnosisStorageException.class, error ->
                assertThat(error.reason()).isEqualTo(DiagnosisStorageException.Reason.INVALID_INPUT));

        verifyNoInteractions(client);
    }

    @Test
    void rejectsPathTraversalBeforeCallingTheProvider() {
        assertThatThrownBy(() -> storage.putTemporary("farms/../secret", new byte[] { 1 }, "image/png"))
                .isInstanceOf(DiagnosisStorageException.class)
                .satisfies(error -> assertThat(((DiagnosisStorageException) error).reason())
                        .isEqualTo(DiagnosisStorageException.Reason.INVALID_INPUT));
        verifyNoInteractions(client);
    }

    @Test
    void mapsAProviderClientErrorToAConservativeUnknownOutcome() {
        when(client.putObject(any(PutObjectRequest.class),
            any(RequestBody.class))).thenThrow(S3Exception.builder().statusCode(503).build());
        String key = "farms/11111111-1111-1111-1111-111111111111/diagnosis-previews/"
                + "22222222-2222-2222-2222-222222222222/" + "a".repeat(64) + ".png";

        assertThatThrownBy(() -> storage.putTemporary(key, new byte[] { 1 }, "image/png"))
                .isInstanceOfSatisfying(DiagnosisStorageException.class, error -> {
                    assertThat(error.reason()).isEqualTo(DiagnosisStorageException.Reason.UNKNOWN);
                    assertThat(error.safeToRelease()).isFalse();
                });
    }
}
