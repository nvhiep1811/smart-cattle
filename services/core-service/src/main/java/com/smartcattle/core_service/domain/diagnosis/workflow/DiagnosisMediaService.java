package com.smartcattle.core_service.domain.diagnosis.workflow;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.api.AuthenticatedSessionOrigins;
import com.smartcattle.core_service.domain.farm.spi.FarmSubscriptionAccess;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisLesionDtos.LocatedScan;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisLesionDtos.Location;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisLesionDtos.LocationRequest;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Where on the animal a saved skin scan was taken. Farm-scoped: a scan of another farm reads as missing, never as
 * forbidden. The photo itself is served by {@link DiagnosisImageDownloadService}.
 */
@Service
@RequiredArgsConstructor
public class DiagnosisMediaService {
    private final FarmCommandGuard guard;
    private final DiagnosisLesionRepository lesions;
    private final FarmSubscriptionAccess lifecycle;
    private final AuthenticatedSessionOrigins origins;

    /** The owner places any scan; a field worker places the scans they took. */
    @Transactional
    public LocatedScan locate(UUID farm, UUID id, LocationRequest request) {
        // Same farm-before-domain order as offboarding and other tenant commands.
        UUID actor = guard.lock(farm, false);
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof User principal)
                || !actor.equals(principal.getId())) throw new AppException(ErrorCode.FORBIDDEN);
        long tokenVersion = principal.getTokenVersion();
        lesions.lockScan(farm, id);
        long generation = origins.current().generation();
        // A revoked actor must not reach commercial admission after waiting for the scan lock.
        if (!lesions.canLocate(farm, id, actor, tokenVersion, generation)) throw new AppException(ErrorCode.FORBIDDEN);
        lifecycle.requireWriteAdmission(farm);
        Instant now = Instant.now();
        var location = new Location(request.side(), request.region(), request.x().setScale(3, RoundingMode.HALF_UP),
                request.y().setScale(3, RoundingMode.HALF_UP));
        // Fresh authority is part of the UPDATE after the scan lock wait, never the JPA membership cache.
        if (!lesions.locate(farm, id, location, actor, tokenVersion, generation, now))
            throw new AppException(ErrorCode.FORBIDDEN);
        return new LocatedScan(id, location, now);
    }
}
