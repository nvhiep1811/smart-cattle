package com.smartcattle.core_service.integration.storage;

import com.smartcattle.core_service.config.properties.R2Properties;
import com.smartcattle.core_service.domain.diagnosis.DiagnosisImageStorage;
import com.smartcattle.core_service.domain.diagnosis.UnavailableDiagnosisImageStorage;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;

/** Keeps local development bootable while using R2 whenever all secure settings are present. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(R2Properties.class)
public class R2StorageConfiguration {
    @Bean(destroyMethod = "close")
    public DiagnosisImageStorage diagnosisImageStorage(R2Properties properties) {
        if (!properties.configured()) return new UnavailableDiagnosisImageStorage();
        var client = S3Client.builder()
            .endpointOverride(properties.endpointUri())
            .region(Region.of("auto"))
            .credentialsProvider(StaticCredentialsProvider.create(
                AwsBasicCredentials.create(properties.accessKey(), properties.secretKey())))
            .serviceConfiguration(S3Configuration.builder()
                .pathStyleAccessEnabled(true)
                .chunkedEncodingEnabled(false)
                .build())
            .httpClientBuilder(UrlConnectionHttpClient.builder())
            .build();
        return new CloudflareR2DiagnosisImageStorage(client, properties);
    }
}
