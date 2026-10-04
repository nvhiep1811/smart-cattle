package com.smartcattle.core_service.integration.attachment;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.io.InputStream;
import java.io.FilterInputStream;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

/** Dedicated adapter: never uses diagnosis key validation, promotion or cleanup. */
public final class R2AttachmentObjectStorage implements AttachmentObjectStorage {
    private final S3Client client;
    private final String bucket;
    public R2AttachmentObjectStorage(S3Client client, String bucket) {
        this.client = Objects.requireNonNull(client);
        if (bucket == null || bucket.isBlank()) throw new IllegalArgumentException("Attachment bucket required");
        this.bucket = bucket;
    }
    @Override public boolean probeAvailable() {
        try {
            return client.headBucket(HeadBucketRequest.builder().bucket(bucket)
                    .overrideConfiguration(c -> c.apiCallTimeout(Duration.ofSeconds(5))
                            .apiCallAttemptTimeout(Duration.ofSeconds(5))).build()) != null;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }
    @Override public void put(UUID farm, UUID id, UUID attempt, Path file, String sha256) {
        if (sha256 == null || !sha256.matches("[0-9a-f]{64}")) throw new AppException(ErrorCode.INVALID_INPUT);
        client.putObject(PutObjectRequest.builder().bucket(bucket).key(key(farm,id,attempt))
                .ifNoneMatch("*").contentType("application/octet-stream").cacheControl("no-store")
                .metadata(Map.of("sha256", sha256)).build(), RequestBody.fromFile(file));
    }
    @Override public Optional<StoredObject> head(UUID farm, UUID id, UUID attempt) {
        String key = key(farm,id,attempt);
        try {
            var object = client.headObject(HeadObjectRequest.builder().bucket(bucket).key(key).build());
            return Optional.of(new StoredObject(object.contentLength(), object.metadata().get("sha256")));
        } catch (S3Exception exception) {
            if (exception.statusCode() == 404) return Optional.empty();
            throw exception;
        }
    }
    @Override public InputStream open(UUID farm, UUID id, UUID attempt) {
        var response=client.getObject(GetObjectRequest.builder().bucket(bucket).key(key(farm,id,attempt)).build());
        return new FilterInputStream(response) {
            @Override public void close() { response.abort(); }
        };
    }
    @Override public void delete(UUID farm, UUID id, UUID attempt) {
        client.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(key(farm,id,attempt)).build());
    }
    @Override public void close() { client.close(); }
    private String key(UUID farm, UUID id, UUID attempt) {
        if (farm == null || id == null || attempt == null) throw new AppException(ErrorCode.INVALID_INPUT);
        return "farms/" + farm + "/attachments/" + id + "/" + attempt + ".bin";
    }
}
