package com.smartcattle.core_service.integration.ai.credentials;

import org.springframework.boot.context.properties.ConfigurationProperties;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

@ConfigurationProperties("app.ai.credentials")
public class FarmAiCredentialProperties {
    public enum Maintenance { NONE, REWRAP }
    private boolean enabled, hybridEnabled;
    private String activeKeyId;
    private Map<String, String> keyFiles = Map.of();
    private Maintenance maintenance = Maintenance.NONE;
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public boolean isHybridEnabled() { return hybridEnabled; }
    public void setHybridEnabled(boolean value) { hybridEnabled = value; }
    public String getActiveKeyId() { return activeKeyId; }
    public void setActiveKeyId(String value) { activeKeyId = value; }
    public Map<String, String> getKeyFiles() { return keyFiles; }
    public void setKeyFiles(Map<String, String> value) { keyFiles = value == null ? Map.of() : Map.copyOf(value); }
    public Maintenance getMaintenance() { return maintenance; }
    public void setMaintenance(Maintenance value) { maintenance = value; }
    public FarmAiCredentialCipher loadCipher() {
        var material = new HashMap<String, byte[]>();
        try {
            if (hybridEnabled && !enabled || maintenance == null) throw new IllegalArgumentException();
            if (!enabled) return new FarmAiCredentialCipher(Map.of(), null);
            if (keyFiles.isEmpty() || keyFiles.size() > 16 || activeKeyId == null) throw new IllegalArgumentException();
            for (var entry : keyFiles.entrySet()) {
                Path file = Path.of(entry.getValue());
                if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > 4096) throw new IllegalArgumentException();
                try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
                    byte[] contents = input.readNBytes(4097);
                    if (contents.length > 4096) throw new IllegalArgumentException();
                    material.put(entry.getKey(), Base64.getDecoder().decode(new String(contents, StandardCharsets.US_ASCII).strip()));
                    Arrays.fill(contents, (byte) 0);
                }
            }
            return new FarmAiCredentialCipher(material, activeKeyId);
        } catch (Exception failure) { throw new IllegalArgumentException("Invalid AI credential keyring"); }
        finally { material.values().forEach(bytes -> Arrays.fill(bytes, (byte) 0)); }
    }
    @Override public String toString() { return "FarmAiCredentialProperties[redacted]"; }
}
