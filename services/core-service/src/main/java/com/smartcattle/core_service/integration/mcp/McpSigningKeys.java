package com.smartcattle.core_service.integration.mcp;

import com.nimbusds.jose.jwk.RSAKey;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.util.Base64;

/** No network fetching or generated production signing material. Operator ACLs remain mandatory. */
public final class McpSigningKeys {
    private McpSigningKeys() { }
    public static RSAKey load(Path file, String keyId) {
        try {
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > 16384) throw new IllegalArgumentException();
            String pem = Files.readString(file).trim();
            String header = "-----BEGIN PRIVATE KEY-----", footer = "-----END PRIVATE KEY-----";
            if (!pem.startsWith(header) || !pem.endsWith(footer)) throw new IllegalArgumentException();
            byte[] der = Base64.getDecoder().decode(pem.substring(header.length(), pem.length() - footer.length()).replaceAll("\\s", ""));
            var factory = KeyFactory.getInstance("RSA");
            var privateKey = (RSAPrivateCrtKey) factory.generatePrivate(new PKCS8EncodedKeySpec(der));
            if (privateKey.getModulus().bitLength() < 2048) throw new IllegalArgumentException();
            var publicKey = (RSAPublicKey) factory.generatePublic(new RSAPublicKeySpec(privateKey.getModulus(), privateKey.getPublicExponent()));
            return new RSAKey.Builder(publicKey).privateKey(privateKey).keyID(keyId).build();
        } catch (Exception failure) {
            throw new IllegalStateException("MCP signing key is unavailable or invalid");
        }
    }
}
