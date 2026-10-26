package com.smartcattle.core_service.integration.mcp;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.util.Base64;
import static org.assertj.core.api.Assertions.*;

class McpSigningKeysTest {
    @TempDir Path directory;
    @Test void onlyAnExplicitOperatorRsaPrivateKeyIsLoaded() throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA"); generator.initialize(2048); var keys = generator.generateKeyPair();
        Path file = directory.resolve("fixture.pem");
        Files.writeString(file, "-----BEGIN PRIVATE KEY-----\n" + Base64.getMimeEncoder(64, new byte[]{'\n'})
                .encodeToString(keys.getPrivate().getEncoded()) + "\n-----END PRIVATE KEY-----\n");
        var loaded = McpSigningKeys.load(file, "fixture-key");
        assertThat(loaded.toRSAPublicKey()).isEqualTo(keys.getPublic());
        assertThat(loaded.isPrivate()).isTrue();
        assertThat(loaded.toPublicJWK().toJSONString()).doesNotContain("\"d\":", "\"p\":", "\"q\":");
    }
    @Test void missingMalformedOversizedAndWeakKeysFailClosedWithoutLeakingContents() throws Exception {
        Path file = directory.resolve("fixture.pem");
        assertThatThrownBy(() -> McpSigningKeys.load(file, "fixture-key")).hasMessage("MCP signing key is unavailable or invalid").hasNoCause();
        for (String content : new String[]{"PRIVATE_BAD_KEY", "x".repeat(16385)}) {
            Files.writeString(file, content);
            assertThatThrownBy(() -> McpSigningKeys.load(file, "fixture-key")).hasMessage("MCP signing key is unavailable or invalid").hasNoCause();
        }
        var generator = KeyPairGenerator.getInstance("RSA"); generator.initialize(1024);
        Files.writeString(file, "-----BEGIN PRIVATE KEY-----\n" + Base64.getEncoder().encodeToString(generator.generateKeyPair().getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----\n");
        assertThatThrownBy(() -> McpSigningKeys.load(file, "fixture-key")).hasMessage("MCP signing key is unavailable or invalid");
    }
}
