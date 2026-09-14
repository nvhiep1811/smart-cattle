package com.smartcattle.core_service.integration.ai;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.*;

class VisionContractTest {
    private static final String VALID = """
        {"code":"SUCCESS","message":"Image assessment completed.","data":{
          "predicted_label":"LSD","confidence":87.5,"model_version":"v1",
          "disease_name":"LSD","description":"Preliminary label",
          "is_healthy":false,"processing_time_ms":12.5,"disclaimer":"Not a clinical diagnosis"}}
        """;
    private final VisionResponseDecoder decoder = new VisionResponseDecoder();
    private final ApplicationContextRunner context = new ApplicationContextRunner()
        .withUserConfiguration(PropertiesConfiguration.class);

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(VisionProperties.class)
    static class PropertiesConfiguration {}

    @Test void validLabelsPreserveDataWithoutClinicalInference() {
        var lsd = decoder.decode(bytes(VALID));
        assertThat(lsd.predictedLabel()).isEqualTo(VisionResult.Label.LSD);
        assertThat(lsd.confidence()).isEqualTo(87.5);
        assertThat(lsd.isHealthy()).isFalse();
        assertThat(lsd.modelVersion()).isEqualTo("v1");
        assertThat(lsd.processingTimeMs()).isEqualTo(12.5);
        var healthy = decoder.decode(bytes(VALID.replace("\"LSD\"", "\"HEALTHY\"")
            .replace("\"is_healthy\":false", "\"is_healthy\":true")));
        assertThat(healthy.predictedLabel()).isEqualTo(VisionResult.Label.HEALTHY);
        assertThat(healthy.isHealthy()).isTrue();
    }

    @Test void malformedOrUntrustedOutputNeverBecomesSuccess() {
        for (String invalid : List.of(
            "null", "[]", "private upstream details", VALID + "{}",
            VALID.replace("87.5", "\"87.5\""), VALID.replace("87.5", "true"),
            VALID.replace("87.5", "-1"), VALID.replace("87.5", "101"),
            VALID.replace("87.5", "1e9999"), VALID.replace("87.5", "NaN"),
            VALID.replace("\"confidence\":87.5,", ""),
            VALID.replace("\"confidence\":87.5", "\"confidence\":1,\"confidence\":87.5"),
            VALID.replace("\"LSD\"", "\"MANGE\""),
            VALID.replace("\"is_healthy\":false", "\"is_healthy\":true"),
            VALID.replace("\"is_healthy\":false", "\"is_healthy\":\"false\""),
            VALID.replace("\"v1\"", "\" \""), VALID.replace("\"v1\"", "\"" + "v".repeat(101) + "\""),
            VALID.replace("12.5", "-1"), VALID.replace("12.5", "\"12.5\""),
            VALID.replace("\"Preliminary label\"", "null"),
            VALID.replace("\"SUCCESS\"", "\"FAILED\""),
            VALID.replace("\"data\":{", "\"extra\":1,\"data\":{")
        )) {
            assertThatThrownBy(() -> decoder.decode(bytes(invalid)))
                .as(invalid).isInstanceOfSatisfying(VisionClientException.class, e -> {
                    assertThat(e.reason()).isEqualTo(VisionClientException.Reason.INVALID_RESPONSE);
                    assertThat(e.getMessage()).doesNotContain("private");
                    assertThat(e.getCause()).isNull();
                });
        }
    }

    @Test void disabledDefaultsBindWithoutToken() {
        context.run(c -> {
            assertThat(c).hasNotFailed();
            var p = c.getBean(VisionProperties.class);
            assertThat(p.enabled()).isFalse();
            assertThat(p.serviceToken()).isEmpty();
            assertThat(p.requestTimeout()).isGreaterThan(p.connectTimeout());
        });
    }

    @Test void enabledConfigurationRequiresSecretAndRedactsIt() {
        context.withPropertyValues("app.ai.enabled=true").run(c -> assertThat(c).hasFailed());
        context.withPropertyValues("app.ai.enabled=true", "app.ai.service-token=test-secret")
            .run(c -> {
                assertThat(c).hasNotFailed();
                assertThat(c.getBean(VisionProperties.class).toString()).doesNotContain("test-secret");
            });
    }

    @Test void unsafeOriginsAndResourceLimitsFailBinding() {
        for (String property : List.of(
            "base-url=file:///etc/passwd", "base-url=http://user:pass@localhost",
            "base-url=http://localhost/path", "base-url=http://localhost?x=1",
            "base-url=http://localhost#fragment", "connect-timeout=0s",
            "connect-timeout=5s", "request-timeout=-1s", "max-concurrent-calls=0",
            "max-concurrent-calls=17", "max-response-bytes=0", "max-response-bytes=1048577",
            "service-token=bad token", "service-token=tiếngViệt")) {
            context.withPropertyValues("app.ai." + property).run(c -> assertThat(c).hasFailed());
        }
    }

    private static byte[] bytes(String value) { return value.getBytes(StandardCharsets.UTF_8); }
}
