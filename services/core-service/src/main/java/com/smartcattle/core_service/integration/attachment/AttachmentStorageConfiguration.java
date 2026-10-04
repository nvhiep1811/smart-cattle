package com.smartcattle.core_service.integration.attachment;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.config.properties.AttachmentProperties;
import com.smartcattle.core_service.config.properties.R2Properties;
import java.io.InputStream;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.core.retry.RetryPolicy;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;

@Configuration(proxyBeanMethods = false)
public class AttachmentStorageConfiguration {
    @Bean(destroyMethod = "close")
    public AttachmentObjectStorage attachmentObjectStorage(AttachmentProperties attachments, R2Properties r2,
            @Value("${app.attachments.private-bucket:}") String bucket) {
        // Never activate or fall back to the diagnosis bucket without an explicit private bucket setting.
        if (!attachments.enabled() || !r2.configured() || bucket.isBlank()) return new UnavailableStorage();
        var sdk = S3Client.builder().endpointOverride(r2.endpointUri()).region(Region.of("auto"))
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(r2.accessKey(), r2.secretKey())))
                .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).chunkedEncodingEnabled(false).build())
                .overrideConfiguration(ClientOverrideConfiguration.builder().apiCallTimeout(Duration.ofSeconds(60))
                        .apiCallAttemptTimeout(Duration.ofSeconds(60)).retryPolicy(RetryPolicy.builder().numRetries(0).build()).build())
                .httpClientBuilder(UrlConnectionHttpClient.builder().connectionTimeout(Duration.ofSeconds(5))
                        .socketTimeout(Duration.ofSeconds(40))).build();
        return new R2AttachmentObjectStorage(sdk,bucket);
    }
    private static final class UnavailableStorage implements AttachmentObjectStorage {
        private AppException unavailable() { return new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Attachment private storage is unavailable"); }
        @Override public void requireAvailable() { throw unavailable(); }
        @Override public void put(UUID farm, UUID id, UUID attempt, Path file, String hash) { throw unavailable(); }
        @Override public Optional<StoredObject> head(UUID farm, UUID id, UUID attempt) { throw unavailable(); }
        @Override public InputStream open(UUID farm, UUID id, UUID attempt) { throw unavailable(); }
        @Override public void delete(UUID farm, UUID id, UUID attempt) { throw unavailable(); }
    }
}
