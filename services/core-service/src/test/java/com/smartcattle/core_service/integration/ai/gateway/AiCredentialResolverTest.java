package com.smartcattle.core_service.integration.ai.gateway;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.ai_settings.dto.FarmAiDtos.Mode;
import com.smartcattle.core_service.domain.ai_settings.dto.FarmAiDtos.KeyStatus;
import com.smartcattle.core_service.domain.ai_settings.repository.FarmAiRepository;
import com.smartcattle.core_service.domain.ai_settings.service.AiInvocationCoordinator;
import com.smartcattle.core_service.integration.ai.credentials.FarmAiCredentialCipher;
import com.smartcattle.core_service.integration.ai.credentials.FarmAiCredentialCipher.CredentialBinding;
import com.smartcattle.core_service.integration.ai.credentials.FarmAiCredentialCipher.EncryptedCredential;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import static com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class AiCredentialResolverTest {
    private final FarmAiRepository repository = mock(FarmAiRepository.class);
    private final AiInvocationCoordinator coordinator = mock(AiInvocationCoordinator.class);
    private final FarmAiCredentialCipher cipher = new FarmAiCredentialCipher(Map.of("current", new byte[32]), "current");
    private AiCredentialResolver resolver() {
        return new AiCredentialResolver(new PlatformCredentialResolver(new MockEnvironment().withProperty("OPENAI_API_KEY", "platform-fixture-key")), repository, coordinator, cipher);
    }
    private CredentialRef farm(AiInvocationContext context) {
        var binding = context.credentialBindings().get(Provider.OPENAI);
        var encrypted = cipher.encrypt(binding, "farm-fixture-key");
        when(repository.key(context.farmId(), Provider.OPENAI)).thenReturn(Optional.of(new FarmAiRepository.StoredCredential(binding.credentialId(),
                context.farmId(), Provider.OPENAI, 1, 1, KeyStatus.CONFIGURED, encrypted, Instant.now())));
        return new CredentialRef(CredentialSource.FARM, context.farmId(), Provider.OPENAI, binding.credentialId(), 1);
    }
    @Test void farmSecretRemainsIntegrationOnlyAndPlatformRequiresExplicitModeConsent() {
        var context = AiHybridRoutingTest.context(Mode.BYOK); var ref = farm(context); var resolver = resolver();
        try (var key = resolver.requireSecret(context, ref)) {
            assertThat(key.value()).isEqualTo("farm-fixture-key"); assertThat(key.toString()).doesNotContain("farm-fixture-key");
        }
        var platform = new CredentialRef(CredentialSource.PLATFORM, context.farmId(), Provider.OPENAI, null, 0);
        assertThatThrownBy(() -> resolver.requireSecret(context, platform)).isInstanceOf(AppException.class);
        var hybrid = AiHybridRoutingTest.context(Mode.HYBRID);
        try (var key = resolver.requireSecret(hybrid, new CredentialRef(CredentialSource.PLATFORM, hybrid.farmId(), Provider.OPENAI, null, 0))) {
            assertThat(key.value()).isEqualTo("platform-fixture-key");
        }
    }
    @Test void wrongFarmRevokedOrReplacedEnvelopeAndUnknownWrappingKeyFailClosed() {
        var context = AiHybridRoutingTest.context(Mode.BYOK); var ref = farm(context); var resolver = resolver();
        assertThatThrownBy(() -> resolver.requireSecret(context, new CredentialRef(CredentialSource.FARM, UUID.randomUUID(), Provider.OPENAI, ref.credentialId(), 1)))
                .isInstanceOf(AppException.class);
        var binding = new CredentialBinding(context.farmId(), Provider.OPENAI, ref.credentialId(), 2);
        when(repository.key(context.farmId(), Provider.OPENAI)).thenReturn(Optional.of(new FarmAiRepository.StoredCredential(ref.credentialId(), context.farmId(), Provider.OPENAI,
                2, 2, KeyStatus.CONFIGURED, cipher.encrypt(binding, "replacement-fixture-key"), Instant.now())));
        assertThatThrownBy(() -> resolver.requireSecret(context, ref)).isInstanceOf(AppException.class);
        when(repository.key(context.farmId(), Provider.OPENAI)).thenReturn(Optional.of(new FarmAiRepository.StoredCredential(ref.credentialId(), context.farmId(), Provider.OPENAI,
                1, 1, KeyStatus.CONFIGURED, new EncryptedCredential("missing", new byte[30]), Instant.now())));
        assertThatThrownBy(() -> resolver.requireSecret(context, ref)).isInstanceOfSatisfying(GatewayAttemptFailure.class,
                error -> assertThat(error.kind()).isEqualTo(FailureKind.CONFIGURATION));
    }
}
