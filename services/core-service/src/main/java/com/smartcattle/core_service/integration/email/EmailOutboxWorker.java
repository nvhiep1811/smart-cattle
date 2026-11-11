package com.smartcattle.core_service.integration.email;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.List;
import java.util.Map;

@Component
@ConditionalOnProperty(prefix = "app.email.outbox", name = "delivery-enabled", havingValue = "true")
@RequiredArgsConstructor
public class EmailOutboxWorker {
    private final EmailOutboxClaimService claims;
    private final EmailOutboxResultService results;
    private final EmailTemplateRenderer renderer;
    private final EmailOutboxPayloadCipher cipher;
    private final JsonMapper json;
    private final EmailSender sender;
    private final EmailProperties properties;
    private final List<EmailOutboxHandoffGuard> guards;

    @Scheduled(fixedDelayString = "${app.email.outbox.poll-delay:PT30S}")
    public void dispatchOnce() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Email worker cannot join a business transaction");
        if (!properties.outbox().deliveryEnabled() || !sender.available()) return;
        for (int attempted = 0; attempted < properties.outbox().batchSize(); attempted++) {
            var batch = claims.claimBatch(Instant.now());
            if (batch.isEmpty()) return;
            EmailOutboxClaimService.ClaimedEmail claim = batch.getFirst();
            EmailMessage message;
            try {
                Map<String, String> plain = json.readValue(claim.plainVariablesJson(),
                        new TypeReference<Map<String, String>>() {});
                Map<String, String> secrets = claim.secretPayload() == null
                        ? Map.of() : cipher.decrypt(claim.secretPayload());
                message = renderer.render(new EmailTemplateRequest(claim.template(), claim.recipient(),
                        claim.locale(), plain, secrets, claim.expiresAt()));
            } catch (RuntimeException invalidPayload) {
                results.markFailed(claim.id(), claim.leaseToken(), Instant.now(), "EMAIL_PAYLOAD_INVALID");
                continue;
            }
            if (claim.template().requiresHandoffGuard()) {
                var applicable = guards.stream().filter(guard -> guard.templates().contains(claim.template())).toList();
                if (applicable.size() != 1) {
                    results.markFailed(claim.id(), claim.leaseToken(), Instant.now(), "EMAIL_PAYLOAD_INVALID");
                    continue;
                }
                try {
                    if (!applicable.getFirst().allow(claim)) continue;
                } catch (RuntimeException unavailable) {
                    results.markFailed(claim.id(), claim.leaseToken(), Instant.now(), "EMAIL_DELIVERY_FAILED");
                    continue;
                }
            }
            try {
                sender.send(message);
            } catch (RuntimeException deliveryFailure) {
                results.markFailed(claim.id(), claim.leaseToken(), Instant.now(), "EMAIL_DELIVERY_FAILED");
                continue;
            }
            results.markSent(claim.id(), claim.leaseToken(), Instant.now());
        }
    }
}
