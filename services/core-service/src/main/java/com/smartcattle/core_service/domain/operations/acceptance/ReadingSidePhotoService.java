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
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.stereotype.Component;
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
    private static final Duration UPLOAD_LEASE = Duration.ofMinutes(15);
    private static final long MIB = 1024L * 1024;
    private static final int USER_PHOTOS = 64, FARM_PHOTOS = 256;
    private static final long USER_BYTES = 160 * MIB, FARM_BYTES = 640 * MIB;
    @Component
    record ExpiryPolicy(@Value("${app.readings.side-photo-expiry-dry-run:false}") boolean dryRun) { }
    private final ExpiryPolicy expiry;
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
        String key = requestKey == null || requestKey.isBlank() ? null : requestKey.strip();
        if (key != null && key.length() > 128) throw new AppException(ErrorCode.INVALID_INPUT, "Idempotency key is too long");
        var upload = SkinImages.read(image);
        var tx = new TransactionTemplate(transactions);
        var claim = tx.execute(s -> reserve(farm, actor, cattle, side, key, upload));
        var photo = claim.photo();
        if (!claim.owned()) return claim.uploading() ? awaitReady(farm, actor, photo.id()) : view(photo);
        try {
            images.putTemporary(photo.objectKey(), upload);
            tx.executeWithoutResult(s -> {
                guard.lock(farm, false);
                readings.activeCode(farm, cattle).orElseThrow(ReadingSidePhotoService::notFound);
                var now = clock.now();
                if (!skin.complete(farm, photo.id(), now, now.plus(KEPT_UNSENT))) throw unavailable();
            });
            return view(photo);
        } catch (RuntimeException failure) {
            // Also safe after an ambiguous DB commit: never discard a completed or linked photo.
            boolean absent = failure instanceof DiagnosisStorageException storage && storage.safeToRelease();
            try {
                tx.executeWithoutResult(s -> skin.abandon(farm, photo.id(), absent));
            } catch (RuntimeException cleanupFailure) {
                log.warn("Side photo reservation left for expiry ({})", cleanupFailure.getClass().getSimpleName());
            }
            if (failure instanceof AppException app) throw app;
            throw unavailable();
        }
    }

    private record Claim(ReadingSkinRepository.SidePhoto photo, boolean owned, boolean uploading) { }

    private Claim reserve(UUID farm, UUID actor, UUID cattle, String side, String key, SkinImages.Upload upload) {
        guard.lock(farm, false);
        readings.activeCode(farm, cattle).orElseThrow(ReadingSidePhotoService::notFound);
        if (key != null) {
            var previous = skin.attempt(farm, actor, key).or(() -> legacy(farm, actor, cattle, key));
            if (previous.isPresent()) {
                var p = previous.get().photo();
                String expected = SkinImages.temporaryKey(farm, p.id(), upload);
                if (!p.takenBy().equals(actor) || !p.cattleId().equals(cattle) || !p.angle().equals(side)
                        || !p.objectKey().equals(p.taskId() == null ? expected : SkinImages.permanentOf(expected)))
                    throw new AppException(ErrorCode.CONFLICT, "Idempotency key was used with a different request");
                return new Claim(p, false, previous.get().uploading());
            }
        }
        int bytes = upload.bytes().length;
        var pending = skin.pending(farm, actor);
        if (pending.count() >= FARM_PHOTOS || pending.actorCount() >= USER_PHOTOS
                || pending.bytes() + bytes > FARM_BYTES || pending.actorBytes() + bytes > USER_BYTES)
            throw new AppException(ErrorCode.TOO_MANY_REQUESTS, "Pending side photo limit reached");
        var now = clock.now().withNano(0);
        UUID id = UUID.randomUUID();
        var photo = new ReadingSkinRepository.SidePhoto(id, cattle, side, SkinImages.temporaryKey(farm, id, upload),
                upload.mediaType(), actor, null, now, null);
        skin.insertSidePhoto(farm, photo, now.plus(UPLOAD_LEASE), bytes, key);
        return new Claim(photo, true, true);
    }

    private Optional<ReadingSkinRepository.Attempt> legacy(UUID farm, UUID actor, UUID cattle, String key) {
        // Before V265 the request key was only represented in the deterministic photo id.
        UUID id = UUID.nameUUIDFromBytes((farm + ":" + actor + ":" + cattle + ":" + key).getBytes(StandardCharsets.UTF_8));
        return skin.sidePhoto(farm, id).map(p -> new ReadingSkinRepository.Attempt(p, false));
    }

    private SidePhoto awaitReady(UUID farm, UUID actor, UUID id) {
        // Never hold a database connection while the other request writes to object storage.
        for (int retry = 0; retry < 20; retry++) {
            try {
                Thread.sleep(100);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw unavailable();
            }
            var photo = skin.sidePhoto(farm, id);
            if (photo.isPresent()) {
                if (!guard.authorize(farm, false).equals(actor)) throw notFound();
                return view(photo.get());
            }
        }
        throw unavailable();
    }

    private static AppException unavailable() {
        return new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Image storage is temporarily unavailable");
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
            if (expiry.dryRun()) {
                log.info("Expired unsent side photos (dry run): {}", skin.expiredCount(clock.now()));
                return;
            }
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
