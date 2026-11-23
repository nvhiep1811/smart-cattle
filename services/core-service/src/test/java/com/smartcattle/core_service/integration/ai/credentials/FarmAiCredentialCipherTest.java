package com.smartcattle.core_service.integration.ai.credentials;

import com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.Provider;
import com.smartcattle.core_service.integration.ai.credentials.FarmAiCredentialCipher.CredentialBinding;
import com.smartcattle.core_service.integration.ai.credentials.FarmAiCredentialCipher.EncryptedCredential;
import org.junit.jupiter.api.Test;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

class FarmAiCredentialCipherTest {
    private final byte[] wrapping = new byte[32];
    private final CredentialBinding binding = new CredentialBinding(UUID.randomUUID(), Provider.OPENAI, UUID.randomUUID(), 1);
    private FarmAiCredentialCipher cipher() { return new FarmAiCredentialCipher(Map.of("current", wrapping), "current"); }
    @Test void roundTripUsesFreshNonceAndDoesNotExposeSecret() {
        var cipher = cipher();
        var first = cipher.encrypt(binding, "fixture-private-key");
        var second = cipher.encrypt(binding, "fixture-private-key");
        assertThat(first.payload()).isNotEqualTo(second.payload());
        assertThat(new String(first.payload())).doesNotContain("fixture-private-key");
        assertThat(first.toString()).doesNotContain("fixture-private-key");
        try (var secret = cipher.decrypt(binding, first)) {
            assertThat(secret.value()).isEqualTo("fixture-private-key");
            assertThat(secret.toString()).doesNotContain("fixture-private-key");
            secret.close();
            assertThatThrownBy(secret::value).isInstanceOf(IllegalStateException.class);
        }
    }
    @Test void ciphertextCannotMoveAcrossFarmProviderIdOrRevision() {
        var cipher = cipher(); var encrypted = cipher.encrypt(binding, "fixture-private-key");
        for (var wrong : Arrays.asList(
                new CredentialBinding(UUID.randomUUID(), binding.provider(), binding.credentialId(), 1),
                new CredentialBinding(binding.farmId(), Provider.GEMINI, binding.credentialId(), 1),
                new CredentialBinding(binding.farmId(), binding.provider(), UUID.randomUUID(), 1),
                new CredentialBinding(binding.farmId(), binding.provider(), binding.credentialId(), 2))) {
            assertThatThrownBy(() -> cipher.decrypt(wrong, encrypted))
                    .isInstanceOf(IllegalStateException.class).hasMessage("AI credential unavailable").hasNoCause();
        }
    }
    @Test void tamperingMalformedEnvelopeAndUnknownKeyFailClosed() {
        var cipher = cipher(); var encrypted = cipher.encrypt(binding, "fixture-private-key");
        byte[] altered = encrypted.payload(); altered[altered.length - 1] ^= 1;
        for (var wrong : Arrays.asList(new EncryptedCredential("current", altered),
                new EncryptedCredential("missing", encrypted.payload()), new EncryptedCredential("current", new byte[8]))) {
            assertThatThrownBy(() -> cipher.decrypt(binding, wrong)).hasMessage("AI credential unavailable").hasNoCause();
        }
        try (var recovered = cipher.decrypt(binding, encrypted)) { assertThat(recovered.value()).isEqualTo("fixture-private-key"); }
    }
    @Test void rotationRetainsOldDecryptionButWritesNewWrappingKey() {
        var old = new FarmAiCredentialCipher(Map.of("old", wrapping), "old").encrypt(binding, "fixture-private-key");
        byte[] next = new byte[32]; Arrays.fill(next, (byte) 7);
        var cipher = new FarmAiCredentialCipher(Map.of("old", wrapping, "new", next), "new");
        try (var value = cipher.decrypt(binding, old)) {
            var fresh = cipher.encrypt(binding, value.value());
            assertThat(fresh.wrappingKeyId()).isEqualTo("new");
            try (var recovered = cipher.decrypt(binding, fresh)) { assertThat(recovered.value()).isEqualTo("fixture-private-key"); }
        }
    }
    @Test void invalidKeyMaterialAndInvalidSecretNeverEncrypt() {
        assertThatThrownBy(() -> new FarmAiCredentialCipher(Map.of("a", new byte[16]), "a"))
                .hasMessage("Invalid AI credential keyring");
        assertThatThrownBy(() -> new FarmAiCredentialCipher(Map.of("a", wrapping), "missing"))
                .hasMessage("Invalid AI credential keyring");
        for (String input : Arrays.asList(null, "", "   ", "bad\nkey", "\ud800", "x".repeat(4097))) {
            assertThatThrownBy(() -> cipher().encrypt(binding, input)).hasMessage("Invalid AI credential");
        }
    }
}
