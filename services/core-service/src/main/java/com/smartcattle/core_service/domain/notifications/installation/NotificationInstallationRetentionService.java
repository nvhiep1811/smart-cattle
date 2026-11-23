package com.smartcattle.core_service.domain.notifications.installation;

import com.smartcattle.core_service.domain.auth.api.AuthenticatedSessionOrigins;
import com.smartcattle.core_service.domain.auth.api.AuthenticationOrigin;
import com.smartcattle.core_service.domain.notifications.installation.NotificationInstallationDtos.Installation;
import com.smartcattle.core_service.domain.notifications.installation.NotificationInstallationDtos.State;
import com.smartcattle.core_service.domain.notifications.installation.NotificationInstallationRepository.Binding;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Preserve recovery secret/hash and audit; retire only a currently invalid account/login binding. */
@Service
public class NotificationInstallationRetentionService {
    private final NotificationInstallationRepository repository;
    private final AuthenticatedSessionOrigins origins;
    private final TransactionTemplate tx;
    public NotificationInstallationRetentionService(NotificationInstallationRepository repository,
            AuthenticatedSessionOrigins origins, PlatformTransactionManager transactions) {
        this.repository = repository; this.origins = origins; tx = new TransactionTemplate(transactions);
    }

    public int purgeInvalidAccounts(Instant at, int limit) {
        if (limit < 1 || limit > 100) throw new IllegalArgumentException("Invalid installation retention batch size");
        int changed = 0;
        for (var candidate : repository.originReviewCandidates(at, limit))
            if (Boolean.TRUE.equals(tx.execute(status -> revoke(candidate.id(), candidate.userId(), at)))) changed++;
        return changed;
    }

    private boolean revoke(UUID id, UUID user, Instant at) {
        origins.lockLatestGeneration(user); // Same USER -> installation order as login/rebind/revoke.
        var old = repository.lock(id).orElse(null);
        if (old == null || !old.userId().equals(user) || old.installation().state() != State.ACTIVE
                || old.installation().generation() == Long.MAX_VALUE) return false;
        if (repository.currentAccountVersion(user, old.tokenVersion())
                && !origins.isRevoked(new AuthenticationOrigin(user, old.tokenVersion(), old.authenticationGeneration()))) {
            repository.markOriginReviewed(id, at);
            return false;
        }
        var i = old.installation();
        var info = new Installation(i.id(), i.generation() + 1, i.projectId(), i.environment(), i.platform(), i.locale(), State.REVOKED, at);
        var revoked = new Binding(info, user, old.tokenVersion(), old.authenticationGeneration(), old.secretHash(), null, null, old.createdAt());
        repository.update(revoked, i.generation()); repository.audit(revoked, user, "REVOKE");
        return true;
    }
}
