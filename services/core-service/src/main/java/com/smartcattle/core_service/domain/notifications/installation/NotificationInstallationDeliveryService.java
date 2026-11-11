package com.smartcattle.core_service.domain.notifications.installation;

import com.smartcattle.core_service.config.properties.PushNotificationProperties;
import com.smartcattle.core_service.domain.auth.api.AuthenticatedSessionOrigins;
import com.smartcattle.core_service.domain.auth.api.AuthenticationOrigin;
import com.smartcattle.core_service.domain.notifications.api.PushInstallations;
import com.smartcattle.core_service.domain.notifications.installation.InstallationTokenCipher.Context;
import com.smartcattle.core_service.domain.notifications.installation.NotificationInstallationDtos.Installation;
import com.smartcattle.core_service.domain.notifications.installation.NotificationInstallationDtos.State;
import com.smartcattle.core_service.domain.notifications.installation.NotificationInstallationRepository.Binding;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class NotificationInstallationDeliveryService implements PushInstallations {
    private final NotificationInstallationRepository repository;
    private final PushNotificationProperties properties;
    private final ObjectProvider<InstallationTokenCipher> ciphers;
    private final AuthenticatedSessionOrigins origins;
    @Override public List<Reference> candidates(UUID user, long version, Long cutoff) {
        var candidates = repository.candidates(user, version, cutoff, properties.projectId(), properties.environment());
        var revoked = origins.revokedGenerations(user, version, candidates.stream().map(NotificationInstallationRepository.Candidate::authenticationGeneration).distinct().toList());
        return candidates.stream().filter(c -> !revoked.contains(c.authenticationGeneration())).map(NotificationInstallationRepository.Candidate::reference).toList();
    }
    @Override public Optional<Destination> resolve(Reference reference, long version, Long cutoff) {
        return repository.lock(reference.id()).filter(b -> matches(b, reference) && b.tokenVersion() == version
                && (cutoff == null || b.authenticationGeneration() > cutoff)
                && repository.currentAccountVersion(b.userId(), b.tokenVersion())
                && !origins.isRevoked(new AuthenticationOrigin(b.userId(), b.tokenVersion(), b.authenticationGeneration()))
                && b.installation().projectId().equals(properties.projectId())
                && b.installation().environment().equals(properties.environment())).map(b -> {
                    var cipher = ciphers.getIfAvailable();
                    if (cipher == null) throw new IllegalStateException("Push token cipher unavailable");
                    var i = b.installation();
                    return new Destination(cipher.decrypt(new Context(i.id(), b.userId(), i.projectId(), i.environment(), i.generation()), b.ciphertext()),
                            Locale.forLanguageTag(i.locale()));
                });
    }
    @Override public void lock(Reference reference) { repository.lock(reference.id()); }
    @Override public boolean disable(Reference reference, Instant at) {
        var current = repository.lock(reference.id()).filter(b -> matches(b, reference) && repository.currentAccountVersion(b.userId(), b.tokenVersion()));
        if (current.isEmpty()) return false;
        var old = current.orElseThrow(); var i = old.installation();
        if (i.generation() == Long.MAX_VALUE) return false;
        var info = new Installation(i.id(), i.generation() + 1, i.projectId(), i.environment(), i.platform(), i.locale(), State.DISABLED, at);
        var disabled = new Binding(info, old.userId(), old.tokenVersion(), old.authenticationGeneration(), old.secretHash(), null, null, old.createdAt());
        repository.update(disabled, i.generation()); repository.audit(disabled, old.userId(), "DISABLE"); return true;
    }
    private boolean matches(Binding b, Reference ref) {
        return b.userId().equals(ref.userId()) && b.installation().generation() == ref.generation()
                && b.installation().state() == State.ACTIVE && b.fingerprint() != null
                && MessageDigest.isEqual(b.fingerprint(), ref.fingerprint());
    }
}
