package com.smartcattle.core_service.domain.operations.intake;

import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.ReadingsTriageResult;
import com.smartcattle.core_service.domain.operations.acceptance.ReadingsTriage;
import com.smartcattle.core_service.domain.operations.acceptance.ReadingsTriage.Signal;
import com.smartcattle.core_service.domain.operations.intake.IntakeOrderDtos.TriageRequest;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisStorageException;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceService;
import com.smartcattle.core_service.domain.operations.healthcase.HealthSignBook;
import com.smartcattle.core_service.domain.operations.intake.IntakeOrderDtos.CattleIntake;
import com.smartcattle.core_service.domain.operations.intake.IntakeOrderDtos.Line;
import com.smartcattle.core_service.domain.operations.intake.IntakeOrderDtos.LineRecord;
import com.smartcattle.core_service.domain.operations.intake.IntakeOrderDtos.Scan;
import com.smartcattle.core_service.domain.operations.intake.IntakeOrderDtos.TagChoice;
import com.smartcattle.core_service.domain.cattle.api.EarTagStock;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.domain.operations.shared.SkinImages;
import com.smartcattle.core_service.domain.operations.shared.SkinSet;
import com.smartcattle.core_service.domain.subscription.usage.AiAdmissionHandle;
import com.smartcattle.core_service.domain.subscription.usage.AiRequestFingerprint;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Accepted;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiAdmission;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiCompletion;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiOperationKind;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiRequest;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiResultRef;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Pending;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Replay;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.Terminal;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageException;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageService;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.VisionClient;
import com.smartcattle.core_service.integration.ai.VisionClientException;
import com.smartcattle.core_service.integration.ai.VisionResult;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

/**
 * Nhập bò, the field's part: the people doing an intake record each cow (weight, temperature, healthy or its signs, the
 * order's barn or isolation for a cow that is not well), photograph its skin (its set, SkinSet: a photo of each side and
 * two AI close-ups pinned on them) and, for a cow the owner left to arrive with its own tag, set that tag, while the work is
 * open. Nothing joins the herd yet; the owner accepting the intake does that.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class IntakeLineService {
    private final FarmCommandGuard guard;
    private final TenantContext tenant;
    private final IntakeOrderRepository repo;
    private final AcceptanceService acceptance;
    private final OperationsClock clock;
    private final VisionClient vision;
    private final SkinImages images;
    private final PlatformTransactionManager transactions;
    private final AiUsageService usage;
    private final HealthSignBook signBook;
    private final EarTagStock tags;
    private final ReadingsTriage triage;

    /** One cow recorded (again, while the work is open): the order's barn unless an isolation barn is named. */
    @Transactional
    public Line record(UUID farm, UUID task, int position, LineRecord r) {
        UUID actor = guard.lock(farm, false);
        requireOpen(farm, task);
        UUID line = repo.lineAt(farm, task, position).orElseThrow(IntakeLineService::notFound);
        var signs = r.signs() == null ? List.<String>of() : r.signs().stream().distinct().toList();
        var others = r.otherSigns() == null ? List.<String>of() : r.otherSigns().stream().map(String::strip).distinct().toList();
        signBook.triage(farm, signs, r.temperature());
        // The condition (V199): the signs of illness the server sees are it, and Khoẻ never goes with one.
        var signals = signals(farm, line, r.temperature(), signs, others);
        if (r.healthy() && !signals.isEmpty()) throw invalid("A cow showing signs of illness is not healthy");
        if (!r.healthy() && signals.isEmpty()) throw invalid("Say the cow is healthy or name the signs it shows");
        var head = repo.head(farm, task).orElseThrow(IntakeLineService::notFound);
        // Not named: the barn the order placed this cow in (a big intake fills several barns).
        UUID barn = r.barnId() == null ? repo.lineBarn(farm, line).orElse(head.barnId()) : r.barnId();
        if (repo.barns(farm, head.id(), head.barnId()).stream().noneMatch(b -> b.id().equals(barn)))
            throw invalid("A cow goes into one of the intake's barns or an isolation barn");
        repo.record(farm, line, new LineRecord(r.weightKg(), r.temperature(), r.healthy(), signs, others, barn), signals, barn, actor,
                clock.now());
        return line(farm, task, position);
    }

    /** What the cow shows as the worker types, judged as its record would be (nothing is saved). */
    @Transactional(readOnly = true)
    public ReadingsTriageResult judge(UUID farm, UUID task, int position, TriageRequest r) {
        guard.authorize(farm, false);
        requireOpen(farm, task);
        UUID line = repo.lineAt(farm, task, position).orElseThrow(IntakeLineService::notFound);
        var signs = r.signs() == null ? List.<String>of() : r.signs().stream().distinct().toList();
        var others = r.otherSigns() == null ? List.<String>of() : r.otherSigns().stream().map(String::strip).distinct().toList();
        signBook.triage(farm, signs, r.temperature());
        var result = triage.triage(r.temperature(), null, null, signs, others.size(), repo.aiScans(farm, line), signBook.lookup(farm));
        return new ReadingsTriageResult(result.urgent() ? "URGENT" : "NORMAL", result.signals());
    }

    /**
     * The signs of illness the server sees in a cow of the intake, as in "Cập nhật thông số" (ReadingsTriage): fever or
     * warm, its AI scans suspecting LSD, its signs. It has no weight before its intake, so no weight lost.
     */
    private List<Signal> signals(UUID farm, UUID line, BigDecimal temperature, List<String> signs, List<String> others) {
        return triage.triage(temperature, null, null, signs, others.size(), repo.aiScans(farm, line), signBook.lookup(farm)).signals();
    }

    /**
     * After the cow's AI scans change: its signals again. A condition they no longer bear out (Khoẻ with a sign of
     * illness, not healthy with none) is cleared: the cow is not recorded any more and its condition is chosen again.
     */
    private void resignal(UUID farm, UUID line) {
        var state = repo.lineState(farm, line);
        var signals = signals(farm, line, state.temperature(), state.signs(), state.otherSigns());
        boolean clear = state.healthy() != null && state.healthy() == !signals.isEmpty();
        repo.resignal(farm, line, signals, clear);
    }

    /**
     * A skin photo of the cow scanned by the AI, metered on the farm's vision allowance like a diagnosis, and kept with
     * the diagnosis images: a close-up of the cow's set, two at most. One the AI suspects is placed after (place). No
     * transaction spans the model or the storage; the work is checked open before and again when the scan is written. A
     * retried request (same key) gives back the scan it made.
     */
    public Scan scan(UUID farm, UUID task, int position, MultipartFile image, String requestKey) {
        UUID actor = guard.authorize(farm, false);
        var read = new TransactionTemplate(transactions);
        read.setReadOnly(true);
        UUID line = read.execute(s -> {
            requireOpen(farm, task);
            UUID id = repo.lineAt(farm, task, position).orElseThrow(IntakeLineService::notFound);
            SkinSet.roomForCloseUp(repo.closeUpCount(farm, id));
            return id;
        });
        var upload = SkinImages.read(image);
        // The allowance keys a request by month: a bare UUID (or none) is taken as this month's.
        String month = YearMonth.now(ZoneOffset.UTC).toString();
        String key = requestKey == null || requestKey.isBlank() ? month + ":" + UUID.randomUUID()
                : requestKey.strip().matches("[0-9a-fA-F-]{36}") ? month + ":" + requestKey.strip() : requestKey.strip();
        var admission = usage.admit(new AiRequest(farm, actor, AiOperationKind.INTAKE_SCAN, line, key,
                AiRequestFingerprint.intakeScan(line, upload.digest(), upload.mediaType())));
        if (admission instanceof Replay replay)
            return repo.scan(farm, replay.result().resourceId()).orElseThrow(() -> new AppException(ErrorCode.AI_REQUEST_EXPIRED));
        AiAdmissionHandle handle = accepted(admission);
        UUID id = handle.operationId();
        String temporary = SkinImages.temporaryKey(farm, id, upload);
        String kept = SkinImages.permanentKey(farm, id, upload);
        AiFailureEvidence evidence = AiFailureEvidence.NO_DISPATCH;
        boolean stored = false;
        try {
            if (!usage.dispatch(handle)) throw new AppException(ErrorCode.AI_REQUEST_EXPIRED);
            evidence = AiFailureEvidence.UNKNOWN;
            VisionResult result = vision.diagnose(upload.bytes(), upload.mediaType()).assessedFresh();
            evidence = AiFailureEvidence.COMPLETE_NO_RESULT;
            images.putTemporary(temporary, upload);
            images.keep(temporary, kept);
            stored = true;
            var reasons = new ArrayList<String>();
            result.assessment().reasonCodes().forEach(c -> reasons.add(c.name()));
            result.screeningGuidance().reasonCodes().forEach(c -> { if (!reasons.contains(c.name())) reasons.add(c.name()); });
            boolean review = result.assessment().status().name().equals("NEEDS_REVIEW");
            return usage.complete(handle, () -> guard.lock(farm, false), () -> {
                requireOpen(farm, task);
                SkinSet.roomForCloseUp(repo.closeUpCount(farm, line));
                repo.insertScan(farm, line, id, kept, upload.mediaType(), result.predictedLabel().name(),
                        BigDecimal.valueOf(result.confidence()).setScale(2, RoundingMode.HALF_UP), result.modelVersion(), review,
                        reasons, clock.now(), actor);
                resignal(farm, line);
                return new AiCompletion<>(repo.scan(farm, id).orElseThrow(),
                        new AiResultRef(AiOperationKind.INTAKE_SCAN, id, null, null, null));
            });
        } catch (RuntimeException error) {
            AppException response;
            if (error instanceof VisionClientException visionError) {
                evidence = visionError.evidence();
                response = vision(visionError);
            } else if (error instanceof DiagnosisStorageException storageError) {
                evidence = storageError.safeToRelease() ? AiFailureEvidence.COMPLETE_NO_RESULT : AiFailureEvidence.UNKNOWN;
                response = new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Image storage is temporarily unavailable");
            } else {
                response = error instanceof AppException app ? app : new AppException(ErrorCode.SERVICE_UNAVAILABLE);
            }
            if (stored) forget(kept);
            try { usage.fail(handle, evidence, response.getErrorCode()); }
            catch (RuntimeException accounting) { log.warn("Could not release a failed intake scan from the allowance"); }
            throw response;
        }
    }

    private static AiAdmissionHandle accepted(AiAdmission admission) {
        if (admission instanceof Accepted accepted) return accepted.handle();
        if (admission instanceof Pending pending) throw new AiUsageException(pending.operationId(), pending.deadline());
        if (admission instanceof Terminal terminal) {
            ErrorCode code;
            try { code = ErrorCode.valueOf(terminal.errorCode()); }
            catch (IllegalArgumentException | NullPointerException invalid) { code = ErrorCode.SERVICE_UNAVAILABLE; }
            throw new AppException(code.getHttpStatus().isError() ? code : ErrorCode.SERVICE_UNAVAILABLE);
        }
        throw new AppException(ErrorCode.CONFLICT);
    }

    /**
     * A plain photo of one side of the whole cow, kept as taken (not screened, not metered), in the cow's set; each side
     * once. The work is checked open before and again under the farm lock; a retried request (same key) gives back the
     * photo it kept.
     */
    public Scan photo(UUID farm, UUID task, int position, MultipartFile image, String angle, String requestKey) {
        UUID actor = guard.authorize(farm, false);
        String side = SkinSet.side(angle);
        var read = new TransactionTemplate(transactions);
        read.setReadOnly(true);
        UUID line = read.execute(s -> {
            requireOpen(farm, task);
            return repo.lineAt(farm, task, position).orElseThrow(IntakeLineService::notFound);
        });
        UUID id = requestKey == null || requestKey.isBlank() ? UUID.randomUUID()
                : UUID.nameUUIDFromBytes((farm + ":" + line + ":" + requestKey.strip()).getBytes(StandardCharsets.UTF_8));
        var again = repo.scan(farm, id);
        if (again.isPresent()) return again.get();
        SkinSet.roomForSide(side, repo.angles(farm, line));
        var upload = SkinImages.read(image);
        String temporary = SkinImages.temporaryKey(farm, id, upload);
        String kept = SkinImages.permanentKey(farm, id, upload);
        try {
            images.putTemporary(temporary, upload);
            images.keep(temporary, kept);
        } catch (DiagnosisStorageException unavailable) {
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Image storage is temporarily unavailable");
        }
        try {
            return new TransactionTemplate(transactions).execute(s -> {
                guard.lock(farm, false);
                requireOpen(farm, task);
                if (repo.scan(farm, id).isEmpty()) SkinSet.roomForSide(side, repo.angles(farm, line));
                repo.insertPhoto(farm, line, id, kept, upload.mediaType(), side, clock.now(), actor);
                return repo.scan(farm, id).orElseThrow();
            });
        } catch (RuntimeException refused) {
            // The same request kept it meanwhile: its file is the one just written (same id and content).
            if (repo.scan(farm, id).isEmpty()) forget(kept);
            throw refused;
        }
    }

    /**
     * The tag of a cow the owner left to arrive with its own (V195 tag_open): the number read off it, new to the farm, or
     * a free tag of the stock given to it when it has none; changed again while the work is open.
     */
    @Transactional
    public Line tag(UUID farm, UUID task, int position, TagChoice r) {
        guard.lock(farm, false);
        requireOpen(farm, task);
        var line = repo.lineTag(farm, task, position).orElseThrow(IntakeLineService::notFound);
        if (!line.open()) throw new AppException(ErrorCode.CONFLICT, "The owner gave this cow its tag");
        String code = r.code().strip().toUpperCase(Locale.ROOT);
        if (code.equals(line.code()) && r.source().equals(line.source())) return line(farm, task, position);
        if (repo.codeInOrder(farm, task, code, line.id()))
            throw new AppException(ErrorCode.CONFLICT, "Another cow of the intake has this tag");
        if (r.source().equals("STOCK")) {
            if (!tags.notFree(farm, List.of(code)).isEmpty()) throw new AppException(ErrorCode.CONFLICT, "Not a free tag of the stock");
        } else {
            if (!tags.known(farm, List.of(code)).isEmpty()) throw new AppException(ErrorCode.CONFLICT, "The farm already has this tag");
            if (!repo.onOpenIntakes(farm, List.of(code)).isEmpty()) throw new AppException(ErrorCode.CONFLICT, "Another intake brings this tag");
        }
        repo.setTag(farm, line.id(), code, r.source());
        return line(farm, task, position);
    }

    /**
     * Where on the cow a close-up the AI suspects was taken: on one of its side photos, at a spot (again, while the work
     * is open). One the AI reads healthy is not placed.
     */
    @Transactional
    public Scan place(UUID farm, UUID task, int position, UUID scan, SkinSet.Pin pin) {
        guard.lock(farm, false);
        requireOpen(farm, task);
        UUID line = repo.lineAt(farm, task, position).orElseThrow(IntakeLineService::notFound);
        var close = repo.scan(farm, scan).filter(s -> "AI".equals(s.kind())).orElseThrow(IntakeLineService::notFound);
        var file = repo.scanFile(farm, scan).filter(f -> line.equals(f.get("line_id"))).orElseThrow(IntakeLineService::notFound);
        if (!Boolean.TRUE.equals(file.get("framed"))) throw notFound();
        SkinSet.place(close.label(), pin, repo.angles(farm, line));
        repo.placeScan(farm, scan, pin);
        return repo.scan(farm, scan).orElseThrow();
    }

    /** A skin photo (AI close-up or side photo) taken by mistake, while the work is open; a side holding close-ups stays. */
    public void unscan(UUID farm, UUID task, int position, UUID scan) {
        String key = new TransactionTemplate(transactions).execute(s -> {
            guard.lock(farm, false);
            requireOpen(farm, task);
            UUID line = repo.lineAt(farm, task, position).orElseThrow(IntakeLineService::notFound);
            var file = repo.scanFile(farm, scan).filter(f -> line.equals(f.get("line_id"))).orElseThrow(IntakeLineService::notFound);
            if (file.get("angle") != null) SkinSet.canTakeOffSide((String) file.get("angle"), repo.closeUpSides(farm, line));
            repo.deleteScan(farm, scan);
            resignal(farm, line);
            return (String) file.get("object_key");
        });
        forget(key);
    }

    /**
     * A scan's photo: for the owner, the people doing the intake, and anyone of the farm once the cow is in the herd.
     * With an edge (SkinImages.serve), the photo shrunk for lists and piles: made once, kept in memory by the stored
     * object (named by its digest), access checked first each time; a photo it cannot shrink goes as it is.
     */
    @Transactional(readOnly = true)
    public void image(UUID farm, UUID scan, Integer edge, HttpServletResponse response) throws IOException {
        guard.authorize(farm, false);
        Map<String, Object> file = repo.scanFile(farm, scan).orElseThrow(IntakeLineService::notFound);
        UUID task = (UUID) file.get("work_task_id");
        boolean doer = acceptance.taskRef(farm, task).map(t -> t.doneBy(tenant.getMembershipId())).orElse(false);
        if (tenant.getRole() != FarmRole.FARM_OWNER && !doer && file.get("cattle_id") == null) throw notFound();
        images.serve(farm, scan, (String) file.get("object_key"), edge, response);
    }

    /** How a cow of the herd came in, when it came by an intake. */
    @Transactional(readOnly = true)
    public CattleIntake forCattle(UUID farm, UUID cattle) {
        guard.authorize(farm, false);
        return repo.forCattle(farm, cattle).orElseThrow(IntakeLineService::notFound);
    }

    /** The people doing the work, while it is started and not handed in (or handed back to them). */
    private void requireOpen(UUID farm, UUID task) {
        var ref = acceptance.taskRef(farm, task).orElseThrow(IntakeLineService::notFound);
        if (!ref.doneBy(tenant.getMembershipId())) throw notFound();
        if (!ref.status().equals("IN_PROGRESS")) throw new AppException(ErrorCode.CONFLICT, "Start the work before recording it");
        var spec = acceptance.specs(farm, List.of(task));
        if (!spec.isEmpty() && Set.of("SUBMITTED", "ACCEPTED").contains(spec.get(0).review().state()))
            throw new AppException(ErrorCode.CONFLICT, "Handed-in work is not changed");
    }

    private Line line(UUID farm, UUID task, int position) {
        return repo.byTask(farm, task).orElseThrow().lines().stream().filter(l -> l.position() == position).findFirst().orElseThrow();
    }

    private static AppException vision(VisionClientException e) {
        return switch (e.reason()) {
            case IMAGE_OUT_OF_SCOPE -> new AppException(ErrorCode.IMAGE_OUT_OF_SCOPE);
            case IMAGE_SCOPE_UNCERTAIN -> new AppException(ErrorCode.IMAGE_SCOPE_UNCERTAIN);
            case INVALID_INPUT -> invalid("Image is not valid for analysis");
            default -> new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Image analysis service is temporarily unavailable");
        };
    }

    private void forget(String key) {
        if (key == null) return;
        try { images.deletePermanent(key); }
        catch (RuntimeException e) { log.warn("Could not delete an intake scan image"); }
    }

    private static AppException invalid(String message) { return new AppException(ErrorCode.INVALID_INPUT, message); }
    private static AppException notFound() { return new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found in selected farm"); }
}
