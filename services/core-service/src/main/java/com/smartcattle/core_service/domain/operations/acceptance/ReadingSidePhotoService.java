package com.smartcattle.core_service.domain.operations.acceptance;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisStorageException;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.SidePhoto;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.domain.operations.shared.SkinImages;
import com.smartcattle.core_service.domain.operations.shared.SkinSet;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

/**
 * The side photos of a "Cập nhật thông số" (its skin set, SkinSet), sent before the readings like its AI scans: kept at
 * a temporary key for a day, then taken by the readings that carry them (ReadingReviewService) or let go with their
 * file. Only the worker who took one sees it until it is sent; then the owner and the people of the work.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReadingSidePhotoService {
    /** How long a side photo waits for its readings. */
    static final Duration KEPT_UNSENT = Duration.ofHours(24);
    private final FarmCommandGuard guard;
    private final TenantContext tenant;
    private final ReadingsRepository readings;
    private final AcceptanceRepository repo;
    private final ReadingSkinRepository skin;
    private final SkinImages images;
    private final OperationsClock clock;
    private final PlatformTransactionManager transactions;

    /** One side of a cow photographed; a retried request (same key) gives back the photo it kept. */
    public SidePhoto upload(UUID farm, UUID cattle, String angle, MultipartFile image, String requestKey) {
        UUID actor = guard.authorize(farm, false);
        String side = SkinSet.side(angle);
        var read = new TransactionTemplate(transactions);
        read.setReadOnly(true);
        read.executeWithoutResult(s -> readings.activeCode(farm, cattle).orElseThrow(ReadingSidePhotoService::notFound));
        UUID id = requestKey == null || requestKey.isBlank() ? UUID.randomUUID()
                : UUID.nameUUIDFromBytes((farm + ":" + actor + ":" + cattle + ":" + requestKey.strip()).getBytes(StandardCharsets.UTF_8));
        var again = skin.sidePhoto(farm, id);
        if (again.isPresent()) return view(again.get());
        var upload = SkinImages.read(image);
        String key = SkinImages.temporaryKey(farm, id, upload);
        try {
            images.putTemporary(key, upload);
        } catch (DiagnosisStorageException unavailable) {
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Image storage is temporarily unavailable");
        }
        var now = clock.now().withNano(0);
        try {
            new TransactionTemplate(transactions).executeWithoutResult(s ->
                    skin.insertSidePhoto(farm, id, cattle, side, key, upload.mediaType(), now, actor, now.plus(KEPT_UNSENT)));
        } catch (RuntimeException refused) {
            if (skin.sidePhoto(farm, id).isEmpty()) images.forgetTemporary(key);
            throw refused;
        }
        return view(skin.sidePhoto(farm, id).orElseThrow());
    }

    /** A side photo taken again before the readings are sent: the one taken before goes. */
    @Transactional
    public void remove(UUID farm, UUID id) {
        UUID actor = guard.authorize(farm, false);
        var photo = skin.sidePhoto(farm, id).filter(p -> p.takenBy().equals(actor)).orElseThrow(ReadingSidePhotoService::notFound);
        if (photo.taskId() != null || !skin.deleteUnsent(farm, id))
            throw new AppException(ErrorCode.CONFLICT, "A side photo sent with readings stays with them");
        images.forgetTemporary(photo.objectKey());
    }

    /** A sent side photo, whole or as a thumbnail: for the owner and the people of its work. */
    @Transactional(readOnly = true)
    public void image(UUID farm, UUID id, Integer edge, HttpServletResponse response) throws IOException {
        guard.authorize(farm, false);
        var photo = skin.sidePhoto(farm, id).filter(p -> p.taskId() != null).orElseThrow(ReadingSidePhotoService::notFound);
        boolean doer = repo.task(farm, photo.taskId()).map(t -> t.doneBy(tenant.getMembershipId())).orElse(false);
        // Accepted, the set is in the cow's record: anyone of the farm sees it (as an intake's once the cow is in).
        boolean kept = readings.find(farm, photo.taskId()).map(r -> r.state().equals("ACCEPTED")).orElse(false);
        if (tenant.getRole() != FarmRole.FARM_OWNER && !doer && !kept) throw notFound();
        images.serve(farm, id, photo.objectKey(), edge, response);
    }

    /** The cow's last check in its record, its skin set to look at (a herd check shows it on the cow's card); null if none. */
    @Transactional(readOnly = true)
    public AcceptanceDtos.LastCheck lastCheck(UUID farm, UUID cattle) {
        guard.authorize(farm, false);
        return skin.lastCheck(farm, cattle).orElse(null);
    }

    /** Side photos never sent go after a day, their files queued for deletion; a batch at a time. */
    @Scheduled(fixedDelayString = "${app.readings.side-photo-expiry-delay:PT10M}", initialDelayString = "PT1M")
    public void expire() {
        try {
            new TransactionTemplate(transactions).executeWithoutResult(s ->
                    skin.expire(clock.now(), 200).forEach(images::forgetTemporary));
        } catch (RuntimeException failure) {
            log.warn("Unsent side photos could not be let go ({})", failure.getClass().getSimpleName());
        }
    }

    static SidePhoto view(ReadingSkinRepository.SidePhoto p) {
        return new SidePhoto(p.id(), p.cattleId(), p.angle(), p.takenAt());
    }

    private static AppException notFound() { return new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found in selected farm"); }
}
