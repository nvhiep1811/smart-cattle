package com.smartcattle.core_service.integration.email;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

public class EmailOutboxPayloadCipher {
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    public EmailOutboxPayloadCipher(String key) {
        if (key == null || key.isBlank()) {
            this.key = null;
            return;
        }
        try {
            byte[] decoded = Base64.getDecoder().decode(key);
            if (decoded.length != 32) throw new IllegalArgumentException("Invalid email outbox encryption key");
            this.key = new SecretKeySpec(decoded, "AES");
            Arrays.fill(decoded, (byte) 0);
        } catch (IllegalArgumentException error) {
            throw new IllegalArgumentException("Invalid email outbox encryption key");
        }
    }

    public byte[] encrypt(Map<String, String> variables) {
        if (key == null) throw new IllegalStateException("Email outbox encryption key is required");
        if (variables == null || variables.isEmpty() || variables.size() > 32) {
            throw new IllegalArgumentException("Invalid secret email variables");
        }
        try {
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            DataOutputStream output = new DataOutputStream(data);
            output.writeInt(variables.size());
            for (Map.Entry<String, String> entry : variables.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null || entry.getKey().length() > 100
                        || entry.getValue().length() > 2048) {
                    throw new IllegalArgumentException("Invalid secret email variables");
                }
                output.writeUTF(entry.getKey());
                output.writeUTF(entry.getValue());
            }
            byte[] nonce = new byte[NONCE_BYTES];
            random.nextBytes(nonce);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
            byte[] encrypted = cipher.doFinal(data.toByteArray());
            byte[] payload = new byte[1 + NONCE_BYTES + encrypted.length];
            payload[0] = 1;
            System.arraycopy(nonce, 0, payload, 1, NONCE_BYTES);
            System.arraycopy(encrypted, 0, payload, 1 + NONCE_BYTES, encrypted.length);
            return payload;
        } catch (IOException | GeneralSecurityException error) {
            throw new IllegalStateException("Email payload encryption failed");
        }
    }

    public Map<String, String> decrypt(byte[] payload) {
        if (key == null) throw new IllegalStateException("Email outbox encryption key is required");
        if (payload == null || payload.length < 1 + NONCE_BYTES + 16 || payload[0] != 1) {
            throw new IllegalArgumentException("Invalid encrypted email payload");
        }
        try {
            byte[] nonce = Arrays.copyOfRange(payload, 1, 1 + NONCE_BYTES);
            byte[] encrypted = Arrays.copyOfRange(payload, 1 + NONCE_BYTES, payload.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
            DataInputStream input = new DataInputStream(new ByteArrayInputStream(cipher.doFinal(encrypted)));
            int count = input.readInt();
            if (count < 1 || count > 32) throw new IllegalArgumentException("Invalid encrypted email payload");
            Map<String, String> variables = new HashMap<>();
            for (int i = 0; i < count; i++) {
                if (variables.putIfAbsent(input.readUTF(), input.readUTF()) != null) {
                    throw new IllegalArgumentException("Invalid encrypted email payload");
                }
            }
            if (input.available() != 0) throw new IllegalArgumentException("Invalid encrypted email payload");
            return Map.copyOf(variables);
        } catch (IOException | GeneralSecurityException error) {
            throw new IllegalArgumentException("Invalid encrypted email payload");
        }
    }
}
