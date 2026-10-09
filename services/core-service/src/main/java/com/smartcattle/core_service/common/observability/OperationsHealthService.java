package com.smartcattle.core_service.common.observability;

import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.core.env.Environment;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Fixed aggregate dimensions only; never a general SQL/metrics browser or a readiness verdict. */
@Service
@RequiredArgsConstructor
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class OperationsHealthService {
    private final OperationsHealthRepository repository;
    private final Environment environment;

    @Transactional(readOnly = true)
    public OperationsHealthDto snapshot() {
        Instant now = Instant.now();
        boolean emailEnabled = environment.getProperty("app.email.outbox.delivery-enabled", Boolean.class, false);
        boolean attachmentsEnabled = environment.getProperty("app.attachments.enabled", Boolean.class, false)
                && environment.getProperty("app.attachments.worker.enabled", Boolean.class, false);
        return repository.snapshot(now, emailEnabled, attachmentsEnabled);
    }
}
