package com.smartcattle.core_service.integration.email;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EmailOutboxPayloadCipherTest {
    private final String key = Base64.getEncoder().encodeToString(new byte[32]);

    @Test
    void tokenIsEncryptedWithAUniqueNonceAndCanBeDecrypted() {
        EmailOutboxPayloadCipher cipher = new EmailOutboxPayloadCipher(key);
        Map<String, String> secret = Map.of("actionUrl", "https://smartcattle.test/verify#token=abc");

        byte[] first = cipher.encrypt(secret);
        byte[] second = cipher.encrypt(secret);

        assertThat(first).isNotEqualTo(second);
        assertThat(new String(first, StandardCharsets.UTF_8)).doesNotContain("token=abc");
        assertThat(cipher.decrypt(first)).isEqualTo(secret);
    }

    @Test
    void tamperedPayloadAndWrongKeyFailClosed() {
        byte[] payload = new EmailOutboxPayloadCipher(key).encrypt(Map.of("token", "abc"));
        byte[] altered = Arrays.copyOf(payload, payload.length);
        altered[altered.length - 1] ^= 1;
        byte[] wrongBytes = new byte[32];
        wrongBytes[0] = 1;
        String otherKey = Base64.getEncoder().encodeToString(wrongBytes);

        assertThatThrownBy(() -> new EmailOutboxPayloadCipher(key).decrypt(altered))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new EmailOutboxPayloadCipher(otherKey).decrypt(payload))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void malformedKeyIsRejected() {
        assertThatThrownBy(() -> new EmailOutboxPayloadCipher("short"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
