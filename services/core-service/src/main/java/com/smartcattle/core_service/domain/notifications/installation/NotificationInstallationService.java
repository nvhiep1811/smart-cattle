package com.smartcattle.core_service.domain.notifications.installation;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.config.properties.PushNotificationProperties;
import com.smartcattle.core_service.domain.auth.api.ApplicationAccountAccess;
import com.smartcattle.core_service.domain.auth.api.AuthenticationOrigin;
import com.smartcattle.core_service.domain.notifications.installation.InstallationTokenCipher.Context;
import com.smartcattle.core_service.domain.notifications.installation.NotificationInstallationDtos.Installation;
import com.smartcattle.core_service.domain.notifications.installation.NotificationInstallationDtos.Register;
import com.smartcattle.core_service.domain.notifications.installation.NotificationInstallationDtos.Registered;
import com.smartcattle.core_service.domain.notifications.installation.NotificationInstallationDtos.Revoke;
import com.smartcattle.core_service.domain.notifications.installation.NotificationInstallationDtos.Rotate;
import com.smartcattle.core_service.domain.notifications.installation.NotificationInstallationDtos.State;
import com.smartcattle.core_service.domain.notifications.installation.NotificationInstallationRepository.Binding;
import com.smartcattle.core_service.integration.push.ExpoPushToken;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Account lock precedes installation lock; no farm locks or provider IO in registry mutations. */
@Service
@RequiredArgsConstructor
@Transactional
public class NotificationInstallationService {
    private final ApplicationAccountAccess accounts;
    private final NotificationInstallationRepository repository;
    private final PushNotificationProperties properties;
    private final ObjectProvider<InstallationTokenCipher> ciphers;

    public Registered register(UUID id, Register request) {
        var cipher = cipher(); var origin = accounts.lockCurrent();
        if (!properties.projectId().equals(request.projectId()) || !properties.environment().equals(request.environment())
                || !ExpoPushToken.valid(request.pushToken())) throw new AppException(ErrorCode.INVALID_INPUT);
        Binding old = repository.lock(id).orElse(null);
        if (old == null) {
            if (request.expectedGeneration() != 0 || request.installationSecret() != null) throw conflict();
        } else {
            var installation = old.installation();
            if (request.expectedGeneration() != installation.generation()
                    || !cipher.matches(id, request.installationSecret(), old.secretHash())
                    || !installation.projectId().equals(request.projectId()) || !installation.environment().equals(request.environment())
                    || installation.platform() != request.platform()) throw conflict();
        }
        long generation = old == null ? 1 : next(old);
        String secret = cipher.newSecret(); var now = Instant.now();
        var info = new Installation(id, generation, request.projectId(), request.environment(), request.platform(), request.locale(), State.ACTIVE, now);
        var binding = new Binding(info, origin.userId(), origin.tokenVersion(), origin.generation(), cipher.secretHash(id, secret),
                cipher.fingerprint(info.projectId(), info.environment(), request.pushToken()),
                cipher.encrypt(context(info, origin.userId()), request.pushToken()), old == null ? now : old.createdAt());
        if (old == null) repository.insert(binding); else repository.update(binding, old.installation().generation());
        repository.audit(binding, origin.userId(), old == null ? "REGISTER" : old.userId().equals(origin.userId()) ? "UPDATE" : "REBIND");
        return new Registered(id, generation, secret);
    }

    public Installation find(UUID id) {
        cipher(); var origin = accounts.lockCurrent();
        return owned(id, origin).installation();
    }

    public Registered rotate(UUID id, Rotate request) {
        var cipher = cipher(); var origin = accounts.lockCurrent(); var old = owned(id, origin);
        if (old.installation().generation() != request.expectedGeneration()) throw conflict();
        String secret = cipher.newSecret(); var info = changed(old, old.installation().state());
        byte[] encrypted = old.ciphertext();
        if (info.state() == State.ACTIVE) {
            String token = cipher.decrypt(context(old.installation(), old.userId()), old.ciphertext());
            encrypted = cipher.encrypt(context(info, old.userId()), token);
        }
        var binding = new Binding(info, old.userId(), origin.tokenVersion(), origin.generation(), cipher.secretHash(id, secret),
                old.fingerprint(), encrypted, old.createdAt());
        repository.update(binding, old.installation().generation()); repository.audit(binding, origin.userId(), "ROTATE");
        return new Registered(id, info.generation(), secret);
    }

    public Installation revoke(UUID id, Revoke request) {
        var cipher = cipher(); var origin = accounts.lockCurrent(); var old = owned(id, origin);
        if (old.installation().generation() != request.expectedGeneration() || !cipher.matches(id, request.installationSecret(), old.secretHash())) throw conflict();
        var info = changed(old, State.REVOKED);
        var binding = new Binding(info, old.userId(), origin.tokenVersion(), origin.generation(), old.secretHash(), null, null, old.createdAt());
        repository.update(binding, old.installation().generation()); repository.audit(binding, origin.userId(), "REVOKE");
        return info;
    }

    private Binding owned(UUID id, AuthenticationOrigin origin) {
        return repository.lock(id).filter(b -> b.userId().equals(origin.userId())).orElseThrow(() -> new AppException(ErrorCode.RESOURCE_NOT_FOUND));
    }
    private InstallationTokenCipher cipher() {
        if (!properties.registrationEnabled()) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        var cipher = ciphers.getIfAvailable();
        if (cipher == null) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        return cipher;
    }
    private Context context(Installation i, UUID user) { return new Context(i.id(), user, i.projectId(), i.environment(), i.generation()); }
    private Installation changed(Binding old, State state) {
        var i = old.installation();
        return new Installation(i.id(), next(old), i.projectId(), i.environment(), i.platform(), i.locale(), state, Instant.now());
    }
    private long next(Binding old) {
        if (old.installation().generation() == Long.MAX_VALUE) throw conflict();
        return old.installation().generation() + 1;
    }
    private AppException conflict() { return new AppException(ErrorCode.CONFLICT); }
}
