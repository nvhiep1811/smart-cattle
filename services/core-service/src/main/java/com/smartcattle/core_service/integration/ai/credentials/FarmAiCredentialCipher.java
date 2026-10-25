package com.smartcattle.core_service.integration.ai.credentials;

import com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.Provider;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Application-side encryption; never serializable through domain/API responses. */
public final class FarmAiCredentialCipher {
    public record CredentialBinding(UUID farmId, Provider provider, UUID credentialId, long credentialRevision) {
        public CredentialBinding {
            Objects.requireNonNull(farmId); Objects.requireNonNull(provider); Objects.requireNonNull(credentialId);
            if (credentialRevision < 1) throw new IllegalArgumentException("Invalid credential binding");
        }
    }
    public record EncryptedCredential(String wrappingKeyId, byte[] payload) {
        public EncryptedCredential { payload = payload == null ? null : payload.clone(); }
        @Override public byte[] payload() { return payload == null ? null : payload.clone(); }
        @Override public String toString() { return "EncryptedCredential[redacted]"; }
    }
    public static final class SecretMaterial implements AutoCloseable {
        private byte[] bytes;
        public SecretMaterial(String value) { bytes = value.getBytes(StandardCharsets.UTF_8); }
        public synchronized String value() {
            if (bytes == null) throw new IllegalStateException("AI credential unavailable");
            return new String(bytes, StandardCharsets.UTF_8);
        }
        @Override public synchronized void close() { if (bytes != null) { Arrays.fill(bytes, (byte) 0); bytes = null; } }
        @Override public String toString() { return "SecretMaterial[redacted]"; }
    }
    private final Map<String, SecretKeySpec> keys;
    private final String active;
    private final SecureRandom random = new SecureRandom();
    public FarmAiCredentialCipher(Map<String, byte[]> material, String active) {
        try {
            if (material == null || material.size() > 16 || (!material.isEmpty() && !material.containsKey(active))) throw new IllegalArgumentException();
            var loaded = new HashMap<String, SecretKeySpec>();
            material.forEach((id, value) -> {
                if (id == null || !id.matches("[A-Za-z0-9_-]{1,64}") || value == null || value.length != 32) throw new IllegalArgumentException();
                loaded.put(id, new SecretKeySpec(value, "AES"));
            });
            keys = Map.copyOf(loaded); this.active = active;
        } catch (RuntimeException invalid) { throw new IllegalArgumentException("Invalid AI credential keyring"); }
    }
    public boolean available() { return active != null && keys.containsKey(active); }
    public String activeKeyId() { return active; }
    public static void requireValidSecret(String value) {
        if (value == null || value.isBlank() || value.length() > 4096 || value.chars().anyMatch(Character::isISOControl)
                || !StandardCharsets.UTF_8.newEncoder().canEncode(value))
            throw new IllegalArgumentException("Invalid AI credential");
    }
    private byte[] aad(CredentialBinding binding) {
        return ("1\0" + binding.farmId() + "\0" + binding.provider().name() + "\0" + binding.credentialId()
                + "\0" + binding.credentialRevision()).getBytes(StandardCharsets.US_ASCII);
    }
    public EncryptedCredential encrypt(CredentialBinding binding, String secret) {
        requireValidSecret(secret);
        if (!available()) throw new IllegalStateException("AI credential unavailable");
        byte[] plaintext = secret.getBytes(StandardCharsets.UTF_8);
        try {
            byte[] nonce = new byte[12]; random.nextBytes(nonce);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, keys.get(active), new GCMParameterSpec(128, nonce)); cipher.updateAAD(aad(binding));
            byte[] encrypted = cipher.doFinal(plaintext), envelope = new byte[13 + encrypted.length];
            envelope[0] = 1; System.arraycopy(nonce, 0, envelope, 1, 12); System.arraycopy(encrypted, 0, envelope, 13, encrypted.length);
            return new EncryptedCredential(active, envelope);
        } catch (Exception failure) { throw new IllegalStateException("AI credential unavailable"); }
        finally { Arrays.fill(plaintext, (byte) 0); }
    }
    public SecretMaterial decrypt(CredentialBinding binding, EncryptedCredential envelope) {
        byte[] plaintext = null;
        try {
            byte[] payload = envelope.payload(); SecretKeySpec key = keys.get(envelope.wrappingKeyId());
            if (key == null || payload == null || payload.length < 29 || payload.length > 16413 || payload[0] != 1) throw new IllegalArgumentException();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, Arrays.copyOfRange(payload, 1, 13)));
            cipher.updateAAD(aad(binding)); plaintext = cipher.doFinal(payload, 13, payload.length - 13);
            String value = new String(plaintext, StandardCharsets.UTF_8); requireValidSecret(value);
            return new SecretMaterial(value);
        } catch (Exception failure) { throw new IllegalStateException("AI credential unavailable"); }
        finally { if (plaintext != null) Arrays.fill(plaintext, (byte) 0); }
    }
    @Override public String toString() { return "FarmAiCredentialCipher[redacted]"; }
}
