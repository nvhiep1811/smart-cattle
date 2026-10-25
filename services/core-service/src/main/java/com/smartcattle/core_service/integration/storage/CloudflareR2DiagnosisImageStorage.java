package com.smartcattle.core_service.integration.storage;

import com.smartcattle.core_service.config.properties.R2Properties;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisImageStorage;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisStorageException;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CopyObjectRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import java.io.FilterInputStream;
import java.io.IOException;
import java.time.Duration;
import java.util.UUID;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;

import static com.smartcattle.core_service.domain.diagnosis.api.DiagnosisStorageException.Reason.*;

/** Cloudflare R2 adapter using its S3-compatible API and server-owned object keys. */
public final class CloudflareR2DiagnosisImageStorage implements DiagnosisImageStorage {
    private static final Pattern TEMPORARY_KEY = Pattern.compile(
        "^farms/[0-9a-f-]{36}/diagnosis-previews/[0-9a-f-]{36}/[0-9a-f]{64}\\.(png|jpg)$");
    private static final Pattern PERMANENT_KEY = Pattern.compile(
        "^farms/[0-9a-f-]{36}/diagnoses/[0-9a-f-]{36}/[0-9a-f]{64}\\.(png|jpg)$");

    private final S3Client client;
    private final R2Properties properties;

    public CloudflareR2DiagnosisImageStorage(S3Client client, R2Properties properties) {
        this.client = Objects.requireNonNull(client);
        this.properties = Objects.requireNonNull(properties);
        if (!properties.configured()) throw new DiagnosisStorageException(NOT_CONFIGURED);
    }

    @Override
    public StoredImage putTemporary(String objectKey, byte[] bytes, String mediaType) {
        validateTemporary(objectKey, bytes, mediaType);
        try {
            client.putObject(PutObjectRequest.builder()
                    .bucket(properties.bucket()).key(objectKey).contentType(mediaType)
                    .metadata(Map.of("purpose", "diagnosis-preview"))
                    .build(), RequestBody.fromBytes(bytes));
            return new StoredImage(objectKey, mediaType, bytes.length);
        } catch (S3Exception ex) {
            throw providerFailure(ex);
        } catch (SdkClientException ex) {
            throw new DiagnosisStorageException(TIMEOUT, ex);
        } catch (RuntimeException ex) {
            throw new DiagnosisStorageException(UNKNOWN, ex);
        }
    }

    @Override
    public void deleteTemporary(String objectKey) {
        validateKey(objectKey, TEMPORARY_KEY, "temporary image key");
        try {
            client.deleteObject(DeleteObjectRequest.builder()
                .bucket(properties.bucket()).key(objectKey).build());
        } catch (S3Exception ex) {
            throw providerFailure(ex);
        } catch (SdkClientException ex) {
            throw new DiagnosisStorageException(TIMEOUT, ex);
        } catch (RuntimeException ex) {
            throw new DiagnosisStorageException(UNKNOWN, ex);
        }
    }

    @Override
    public void deletePermanent(String objectKey) {
        validateKey(objectKey, PERMANENT_KEY, "permanent image key");
        try {
            client.deleteObject(DeleteObjectRequest.builder()
                .bucket(properties.bucket()).key(objectKey).build());
        } catch (S3Exception ex) {
            throw providerFailure(ex);
        } catch (SdkClientException ex) {
            throw new DiagnosisStorageException(TIMEOUT, ex);
        } catch (RuntimeException ex) {
            throw new DiagnosisStorageException(UNKNOWN, ex);
        }
    }

    @Override
    public void promoteTemporary(String temporaryKey, String permanentKey) {
        validateKey(temporaryKey, TEMPORARY_KEY, "temporary image key");
        validateKey(permanentKey, PERMANENT_KEY, "permanent image key");
        try {
            client.copyObject(CopyObjectRequest.builder()
                .sourceBucket(properties.bucket())
                .sourceKey(temporaryKey)
                .destinationBucket(properties.bucket())
                .destinationKey(permanentKey)
                .build());
        } catch (S3Exception ex) {
            throw providerFailure(ex);
        } catch (SdkClientException ex) {
            throw new DiagnosisStorageException(TIMEOUT, ex);
        } catch (RuntimeException ex) {
            throw new DiagnosisStorageException(UNKNOWN, ex);
        }
    }

    @Override
    public void close() { client.close(); }

    @Override public OpenedImage openPermanent(UUID farm,UUID diagnosis,String objectKey,Duration remaining) {
        validateKey(objectKey,PERMANENT_KEY,"permanent image key");
        if(farm==null || diagnosis==null || !objectKey.startsWith("farms/"+farm+"/diagnoses/"+diagnosis+"/")
            || remaining==null || remaining.isZero() || remaining.isNegative() || remaining.compareTo(Duration.ofSeconds(30))>0)
            throw new DiagnosisStorageException(INVALID_INPUT);
        try {
            var stream=client.getObject(GetObjectRequest.builder().bucket(properties.bucket()).key(objectKey)
                .overrideConfiguration(c -> c.apiCallTimeout(remaining).apiCallAttemptTimeout(remaining)).build());
            try {
                var headers=stream.response();String type=headers.contentType();Long length=headers.contentLength();
                if(length==null || length<=0 || length>10485760 || !("image/png".equals(type) || "image/jpeg".equals(type))
                    || "image/jpeg".equals(type)!=objectKey.endsWith(".jpg")) throw new DiagnosisStorageException(UNKNOWN);
                return new OpenedImage(new FilterInputStream(stream) {
                    @Override public void close() throws IOException {stream.abort();}
                },type,length);
            } catch(RuntimeException invalid) {stream.abort();throw invalid;}
        } catch(S3Exception ex) {throw providerFailure(ex);}
        catch(SdkClientException ex) {throw new DiagnosisStorageException(TIMEOUT,ex);}
        catch(DiagnosisStorageException ex) {throw ex;}
        catch(RuntimeException ex) {throw new DiagnosisStorageException(UNKNOWN,ex);}
    }

    private static void validateTemporary(String key, byte[] bytes, String mediaType) {
        validateKey(key, TEMPORARY_KEY, "temporary image key");
        if (bytes == null || bytes.length == 0) throw new DiagnosisStorageException(INVALID_INPUT);
        if (!("image/png".equals(mediaType) || "image/jpeg".equals(mediaType))) {
            throw new DiagnosisStorageException(INVALID_INPUT);
        }
        boolean jpeg = "image/jpeg".equals(mediaType);
        if (jpeg != key.endsWith(".jpg")) throw new DiagnosisStorageException(INVALID_INPUT);
    }

    private static void validateKey(String value, Pattern pattern, String label) {
        if (value == null || !pattern.matcher(value).matches()) {
            throw new DiagnosisStorageException(INVALID_INPUT,
                new IllegalArgumentException("Invalid " + label));
        }
    }

    private static DiagnosisStorageException providerFailure(S3Exception ex) {
        int status = ex.statusCode();
        return new DiagnosisStorageException(status >= 400 && status < 500 ? KNOWN_FAILURE : UNKNOWN, ex);
    }
}
