package com.smartcattle.core_service.integration.attachment;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.assertThat;

/** Source-policy parity only; does not pretend to execute nginx or a deployed gateway. */
class AttachmentGatewayConfigurationTest {
    @ParameterizedTest @ValueSource(strings={"nginx.conf","nginx.prod.conf"})
    void directCoreAndGatewayConfiguredByteLimitsMatch(String name) throws Exception {
        String config=Files.readString(Path.of("../../infrastructure/nginx",name));
        String binary=location(config,"location ~ ^/api/v1/(admin/)?attachments/[^/]+/content$");
        String metadata=location(config,"location ~ ^/api/v1/((admin/)?attachments(/|$)|attachment-drafts$)");
        assertThat(binary).contains("client_max_body_size 10m;","client_body_timeout 20s;",
                "proxy_request_buffering off;","proxy_buffering off;","proxy_read_timeout 150s;","send_timeout 20s;");
        assertThat(metadata).contains("client_max_body_size 16k;","client_body_timeout 20s;");
        assertThat(binary+metadata).doesNotContain("Access-Control-Allow-Origin","upgrade");
    }
    private String location(String config,String selector) {
        int begin=config.indexOf(selector+" {");
        assertThat(begin).as("dedicated attachment location: %s",selector).isNotNegative();
        int end=config.indexOf("\n        }",begin);
        assertThat(end).isGreaterThan(begin);
        return config.substring(begin,end);
    }
}
