package com.smartcattle.core_service.domain.notifications.installation;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Arrays;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Dedicated key, randomized authenticated envelopes and domain-separated keyed token lookup. */
final class InstallationTokenCipher {
    private final byte[] encryptionKey;
    private final byte[] lookupKey;
    private final SecureRandom random = new SecureRandom();

    InstallationTokenCipher(String encodedKey) {
        byte[] master;
        try { master = Base64.getDecoder().decode(encodedKey); }
        catch (RuntimeException invalid) { throw new IllegalArgumentException("Invalid push encryption configuration"); }
        if (master.length != 32) throw new IllegalArgumentException("Invalid push encryption configuration");
        encryptionKey = hmac(master, "smartcattle/push/encryption/v1");
        lookupKey = hmac(master, "smartcattle/push/lookup/v1");
        Arrays.fill(master, (byte) 0);
    }

    record Context(UUID installationId, UUID userId, UUID projectId, String environment, long generation) {
        byte[] aad() {
            return ("smartcattle/push/v1|" + installationId + "|" + userId + "|" + projectId + "|" + environment + "|" + generation)
                    .getBytes(StandardCharsets.UTF_8);
        }
    }

    byte[] encrypt(Context context, String token) {
        byte[] nonce = new byte[12]; random.nextBytes(nonce);
        try {
            var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(encryptionKey, "AES"), new GCMParameterSpec(128, nonce));
            cipher.updateAAD(context.aad());
            byte[] payload = cipher.doFinal(token.getBytes(StandardCharsets.UTF_8));
            return ByteBuffer.allocate(13 + payload.length).put((byte) 1).put(nonce).put(payload).array();
        } catch (GeneralSecurityException failure) { throw new IllegalStateException("Push encryption unavailable"); }
    }

    String decrypt(Context context, byte[] envelope) {
        if (envelope == null || envelope.length < 30 || envelope.length > 512 || envelope[0] != 1)
            throw new IllegalArgumentException("Invalid push token envelope");
        try {
            var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(encryptionKey, "AES"), new GCMParameterSpec(128, envelope, 1, 12));
            cipher.updateAAD(context.aad());
            return new String(cipher.doFinal(envelope, 13, envelope.length - 13), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException failure) { throw new IllegalArgumentException("Invalid push token envelope"); }
    }

    byte[] fingerprint(UUID project, String environment, String token) { return hmac(lookupKey, project + "|" + environment + "|" + token); }
    String newSecret() {
        byte[] bytes = new byte[32]; random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
    byte[] secretHash(UUID installation, String secret) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(("smartcattle/push/secret/v1|" + installation + "|" + secret).getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException failure) { throw new IllegalStateException("Push hashing unavailable"); }
    }
    boolean matches(UUID installation, String secret, byte[] hash) {
        return secret != null && secret.matches("[A-Za-z0-9_-]{43}") && MessageDigest.isEqual(secretHash(installation, secret), hash);
    }
    private static byte[] hmac(byte[] key, String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256"); mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException failure) { throw new IllegalStateException("Push hashing unavailable"); }
    }
    @Override public String toString() { return "InstallationTokenCipher[redacted]"; }
}
