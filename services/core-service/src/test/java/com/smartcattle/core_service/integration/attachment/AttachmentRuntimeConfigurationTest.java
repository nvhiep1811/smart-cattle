package com.smartcattle.core_service.integration.attachment;

import com.smartcattle.core_service.config.properties.AttachmentProperties;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Resolve the real packaged YAML against controlled variables, without importing any local .env. */
class AttachmentRuntimeConfigurationTest {
    private MockEnvironment environment() throws Exception {
        var environment=new MockEnvironment();
        environment.setConversionService(new ApplicationConversionService());
        new YamlPropertySourceLoader().load("attachment-runtime",new ClassPathResource("application.yaml"))
                .forEach(source->environment.getPropertySources().addLast(source));
        return environment;
    }
    @Test void defaultRuntimeIsDisabledWithoutImplicitStorageBudget() throws Exception {
        var environment=environment();
        assertThat(environment.getProperty("app.attachments.enabled",Boolean.class)).isFalse();
        var properties=Binder.get(environment).bind("app.attachments",AttachmentProperties.class).get();
        assertThat(properties.storageMaxBytes()).isZero();
        assertThat(properties.farmStorageMaxBytes()).isZero();
        assertThat(environment.getProperty("app.attachments.worker.enabled",Boolean.class)).isFalse();
    }
    @Test void deploymentVariablesActuallyReachTheirConsumers() throws Exception {
        var environment=environment().withProperty("ATTACHMENTS_ENABLED","true")
                .withProperty("ATTACHMENTS_STORAGE_MAX_BYTES","4294967296")
                .withProperty("ATTACHMENTS_FARM_STORAGE_MAX_BYTES","1073741824")
                .withProperty("ATTACHMENTS_PRIVATE_BUCKET","fixture-private")
                .withProperty("ATTACHMENTS_SCANNER_HOST","clamav")
                .withProperty("ATTACHMENTS_SCANNER_PORT","3311")
                .withProperty("ATTACHMENTS_SPOOL_DIR","/tmp/attachment-fixture")
                .withProperty("ATTACHMENTS_VALIDATOR_CLASSPATH","/fixture/parser.jar")
                .withProperty("ATTACHMENTS_DOWNLOAD_DEADLINE","PT30S")
                .withProperty("ATTACHMENTS_UPLOAD_DEADLINE","PT45S")
                .withProperty("ATTACHMENTS_RECOVERY_DEADLINE","PT60S")
                .withProperty("ATTACHMENTS_WORKER_POLL_DELAY","PT10S")
                .withProperty("ATTACHMENTS_WORKER_ENABLED","true");
        var properties=Binder.get(environment).bind("app.attachments",AttachmentProperties.class)
                .orElse(new AttachmentProperties(false,0,0));
        assertThat(properties.enabled()).isTrue();
        assertThat(properties.storageMaxBytes()).isEqualTo(4294967296L);
        assertThat(properties.farmStorageMaxBytes()).isEqualTo(1073741824L);
        assertThat(environment.getProperty("app.attachments.private-bucket")).isEqualTo("fixture-private");
        assertThat(environment.getProperty("app.attachments.scanner-host")).isEqualTo("clamav");
        assertThat(environment.getProperty("app.attachments.scanner-port",Integer.class)).isEqualTo(3311);
        assertThat(environment.getProperty("app.attachments.spool-dir")).isEqualTo("/tmp/attachment-fixture");
        assertThat(environment.getProperty("app.attachments.validator-classpath")).isEqualTo("/fixture/parser.jar");
        assertThat(environment.getProperty("app.attachments.download-deadline",Duration.class)).isEqualTo(Duration.ofSeconds(30));
        assertThat(environment.getProperty("app.attachments.upload-deadline",Duration.class)).isEqualTo(Duration.ofSeconds(45));
        assertThat(environment.getProperty("app.attachments.recovery-deadline",Duration.class)).isEqualTo(Duration.ofSeconds(60));
        assertThat(environment.getProperty("app.attachments.worker.poll-delay",Duration.class)).isEqualTo(Duration.ofSeconds(10));
        assertThat(environment.getProperty("app.attachments.worker.enabled",Boolean.class)).isTrue();
    }
    @Test void imageBundledValidatorIsNotOverwrittenByAnEmptyYamlDefault() throws Exception {
        var environment=environment().withProperty("APP_ATTACHMENTS_VALIDATOR_CLASSPATH","/app/attachment-validator.jar");
        assertThat(environment.getProperty("app.attachments.validator-classpath")).isEqualTo("/app/attachment-validator.jar");
    }
    @Test void enablingWithoutBudgetsStillFailsBinding() throws Exception {
        var environment=environment().withProperty("ATTACHMENTS_ENABLED","true");
        assertThatThrownBy(()->Binder.get(environment).bind("app.attachments",AttachmentProperties.class).get())
                .hasRootCauseInstanceOf(IllegalArgumentException.class);
    }
}
