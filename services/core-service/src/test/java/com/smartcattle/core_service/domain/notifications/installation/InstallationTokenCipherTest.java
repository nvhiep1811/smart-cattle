package com.smartcattle.core_service.domain.notifications.installation;

import com.smartcattle.core_service.domain.notifications.installation.InstallationTokenCipher.Context;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Security primitive seam: independently checks the approved encryption/secret invariants. */
class InstallationTokenCipherTest {
    private final InstallationTokenCipher cipher = new InstallationTokenCipher("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");
    private final Context context = new Context(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "development", 1);
    private static final String TOKEN = "ExpoPushToken[synthetic-security-fixture]";

    @Test void randomizedEnvelopesRoundTripWithoutPlaintextAtRest() {
        byte[] first = cipher.encrypt(context, TOKEN), second = cipher.encrypt(context, TOKEN);
        assertThat(first).isNotEqualTo(second);
        assertThat(new String(first, StandardCharsets.ISO_8859_1)).doesNotContain(TOKEN);
        assertThat(cipher.decrypt(context, first)).isEqualTo(TOKEN);
        assertThat(cipher.decrypt(context, second)).isEqualTo(TOKEN);
    }
    @Test void everyIdentityAndGenerationPartIsAuthenticated() {
        byte[] encrypted = cipher.encrypt(context, TOKEN);
        for (var swapped : new Context[]{
                new Context(UUID.randomUUID(), context.userId(), context.projectId(), "development", 1),
                new Context(context.installationId(), UUID.randomUUID(), context.projectId(), "development", 1),
                new Context(context.installationId(), context.userId(), UUID.randomUUID(), "development", 1),
                new Context(context.installationId(), context.userId(), context.projectId(), "production", 1),
                new Context(context.installationId(), context.userId(), context.projectId(), "development", 2)}) {
            assertThatThrownBy(() -> cipher.decrypt(swapped, encrypted)).isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Invalid push token envelope");
        }
    }
    @Test void tamperedUnknownAndOversizedEnvelopesFailClosed() {
        byte[] encrypted = cipher.encrypt(context, TOKEN); encrypted[encrypted.length - 1] ^= 1;
        for (byte[] invalid : new byte[][]{encrypted, new byte[0], new byte[600], null})
            assertThatThrownBy(() -> cipher.decrypt(context, invalid)).isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Invalid push token envelope");
    }
    @Test void keyedLookupIsStableButProjectAndEnvironmentScoped() {
        assertThat(cipher.fingerprint(context.projectId(), "development", TOKEN)).hasSize(32)
                .containsExactly(cipher.fingerprint(context.projectId(), "development", TOKEN));
        assertThat(cipher.fingerprint(context.projectId(), "production", TOKEN))
                .isNotEqualTo(cipher.fingerprint(context.projectId(), "development", TOKEN));
        assertThat(cipher.fingerprint(UUID.randomUUID(), "development", TOKEN))
                .isNotEqualTo(cipher.fingerprint(context.projectId(), "development", TOKEN));
    }
    @Test void oneTimeSecretsAreRandomAndHashesAreInstallationBound() {
        String secret = cipher.newSecret(); byte[] hash = cipher.secretHash(context.installationId(), secret);
        assertThat(secret).matches("[A-Za-z0-9_-]{43}").isNotEqualTo(cipher.newSecret());
        assertThat(hash).hasSize(32);
        assertThat(cipher.matches(context.installationId(), secret, hash)).isTrue();
        assertThat(cipher.matches(UUID.randomUUID(), secret, hash)).isFalse();
        assertThat(cipher.matches(context.installationId(), cipher.newSecret(), hash)).isFalse();
        assertThat(cipher.matches(context.installationId(), null, hash)).isFalse();
    }
    @Test void invalidConfigurationAndDiagnosticsDoNotExposeKeyOrDestination() {
        assertThatThrownBy(() -> new InstallationTokenCipher("not-a-key"))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Invalid push encryption configuration");
        assertThat(cipher.toString()).isEqualTo("InstallationTokenCipher[redacted]");
    }
}
