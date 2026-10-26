package com.smartcattle.core_service.domain.diagnosis.workflow;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisLesionDtos.LocatedScan;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisLesionDtos.Location;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisLesionDtos.LocationRequest;
import com.smartcattle.core_service.domain.farm.entity.FarmMembership;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Where on the animal a saved skin scan was taken. Farm-scoped: a scan of another farm reads as missing, never as
 * forbidden. The photo itself is served by {@link DiagnosisImageDownloadService}.
 */
@Service
@RequiredArgsConstructor
public class DiagnosisMediaService {
    private final TenantAccessPolicy access;
    private final DiagnosisLesionRepository lesions;

    /** The owner places any scan; a field worker places the scans they took. */
    @Transactional
    public LocatedScan locate(UUID farm, UUID id, LocationRequest request) {
        var membership = member(farm);
        var scan = lesions.lockScan(farm, id);
        UUID actor = membership.getUser().getId();
        if (membership.getFarmRole() != FarmRole.FARM_OWNER && !scan.createdBy().equals(actor))
            throw new AppException(ErrorCode.FORBIDDEN, "Only the person who took the scan can place it");
        Instant now = Instant.now();
        var location = new Location(request.side(), request.region(), request.x().setScale(3, RoundingMode.HALF_UP),
                request.y().setScale(3, RoundingMode.HALF_UP));
        lesions.locate(farm, id, location, actor, now);
        return new LocatedScan(id, location, now);
    }

    private FarmMembership member(UUID farm) {
        if (farm == null) throw new AppException(ErrorCode.INVALID_INPUT, "X-Farm-Id is required");
        return access.require(farm, false);
    }
}
