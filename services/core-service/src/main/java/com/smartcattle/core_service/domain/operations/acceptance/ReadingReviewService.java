package com.smartcattle.core_service.domain.operations.acceptance;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.domain.cattle.api.CattleIsolation;
import com.smartcattle.core_service.domain.cattle.api.CattleWeighIns;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisReviews;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisReviews.Held;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisReviews.Seen;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisStorageException;
import com.smartcattle.core_service.domain.notifications.api.WorkReviewNotifications;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Check;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.CloseUp;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Readings;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.ReadingsRequest;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.ReadingsSeparation;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.ReadingsTriageResult;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.SkinScan;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Spec;
import com.smartcattle.core_service.domain.operations.acceptance.ReadingsRepository.Place;
import com.smartcattle.core_service.domain.operations.acceptance.ReadingsRepository.Recheck;
import com.smartcattle.core_service.domain.operations.acceptance.ReadingsRepository.Row;
import com.smartcattle.core_service.domain.operations.acceptance.ReadingsTriage.Scan;
import com.smartcattle.core_service.domain.operations.acceptance.ReadingsTriage.Signal;
import com.smartcattle.core_service.domain.operations.acceptance.TaskTaxonomy.Type;
import com.smartcattle.core_service.domain.operations.health.HealthService;
import com.smartcattle.core_service.domain.operations.healthcase.HealthCaseService;
import com.smartcattle.core_service.domain.operations.healthcase.HealthSignBook;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.domain.operations.shared.SkinImages;
import com.smartcattle.core_service.domain.operations.shared.SkinSet;
import com.smartcattle.core_service.domain.operations.work.WorkTaskLifecycleService;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * "Cập nhật thông số": what a worker measured of one cow on their own (temperature, weight, signs, its skin set: a photo
 * of each side and two AI close-ups pinned on them), handed in as their work "Cập nhật thông số · SC-26001" (design: khẩn cấp và điểm nhân viên).
 * The server triages it. Normal readings are held: nothing enters the cow's record until the owner accepts them, then
 * everything does, as the worker's, at the time measured (+1 point). Urgent readings need the worker's choice:
 * <ul>
 * <li>SEND: done now, reviewed after. The cow is separated and its case opened at once; the owner accepts (+2) or
 * refuses, which moves the cow home, closes the case and hands out a re-check.</li>
 * <li>HOLD: the worker says the cow is fine, with a reason. The owner agrees (a false alarm, 0) or not (−2 at once and
 * a re-check).</li>
 * </ul>
 * A re-check is readings work given to someone else; once accepted, what it finds settles the work it came from.
 */
@Service
@RequiredArgsConstructor
public class ReadingReviewService {
    static final String TYPE = "readings";
    private final FarmCommandGuard guard;
    private final TenantContext tenant;
    private final AcceptanceRepository repo;
    private final ReadingsRepository readings;
    private final OperationsClock clock;
    private final WorkReviewNotifications notifications;
    private final DiagnosisReviews scans;
    private final HealthSignBook signBook;
    private final HealthService health;
    private final HealthCaseService cases;
    private final CattleIsolation isolation;
    private final CattleWeighIns weighIns;
    private final ReadingsTriage triage;
    private final WorkerPointsService points;
    private final RecheckService rechecks;
    private final WorkTaskLifecycleService lifecycle;
    private final PlatformTransactionManager transactions;
    private final ReadingSkinRepository skin;
    private final SkinImages images;
    private final TaskTargetService targets;

    /** What the server makes of readings before they are sent; nothing is saved. The field app turns red on URGENT. */
    @Transactional(readOnly = true)
    public ReadingsTriageResult check(UUID farm, ReadingsRequest r) {
        UUID actor = guard.authorize(farm, false);
        code(farm, r.cattleId());
        signBook.triage(farm, list(r.signs()), r.temperature());
        var seen = new ArrayList<Scan>();
        for (UUID p : previews(r))
            scans.preview(farm, actor, p).filter(s -> s.cattleId().equals(r.cattleId()))
                    .ifPresent(s -> seen.add(new Scan(s.label(), s.confidence())));
        var judged = judge(farm, r, seen, clock.now());
        return new ReadingsTriageResult(judged.urgent() ? "URGENT" : "NORMAL", judged.signals());
    }

    /** Saving a scan moves its image to permanent storage first, so the work is handed in after, in its own transaction. */
    public Spec submit(UUID farm, String key, ReadingsRequest r) {
        UUID actor = guard.authorize(farm, false);
        List<UUID> previews = previews(r);
        boolean signs = !list(r.signs()).isEmpty() || !trimmed(r.otherSigns()).isEmpty();
        if (Boolean.FALSE.equals(r.healthy()))
            throw new AppException(ErrorCode.INVALID_INPUT, "Not healthy is told by the signs the cow shows");
        if (Boolean.TRUE.equals(r.healthy()) && signs) throw new AppException(ErrorCode.INVALID_INPUT, "A healthy cow shows no signs");
        // A full check every time (V197): temperature, weight, the condition and the skin.
        if (r.temperature() == null) throw new AppException(ErrorCode.INVALID_INPUT, "Take the cow's temperature");
        if (r.weightKg() == null) throw new AppException(ErrorCode.INVALID_INPUT, "Weigh the cow");
        // The skin set (V200, V201): a photo of each side sent before, and two AI close-ups, each the AI suspects placed on
        // a side photo.
        var closeUps = r.closeUps() == null ? List.<CloseUp>of() : r.closeUps();
        if (closeUps.size() != SkinSet.CLOSE_UPS || previews.size() != SkinSet.CLOSE_UPS)
            throw new AppException(ErrorCode.INVALID_INPUT, "Two AI close-ups of the cow's skin");
        var pins = closeUps.stream().map(c -> c.side() == null && c.pinX() == null && c.pinY() == null ? null
                : SkinSet.pin(c.side(), c.pinX(), c.pinY())).toList();
        var tx = new TransactionTemplate(transactions);
        var sides = sidePhotos(farm, actor, r);
        // A retry after a lost answer finds its side photos sent with the work.
        var sentTo = sides.stream().map(ReadingSkinRepository.SidePhoto::taskId).distinct().toList();
        if (sentTo.size() == 1 && sentTo.getFirst() != null) return tx.execute(s -> repo.spec(farm, sentTo.getFirst()).orElseThrow(this::notFound));
        if (sides.stream().anyMatch(p -> p.taskId() != null))
            throw new AppException(ErrorCode.CONFLICT, "These side photos were sent with other readings");
        // What the AI read in each close-up (a scan not the caller's reads as none: saving it refuses it below).
        var labels = tx.execute(s -> previews.stream().map(p -> scans.preview(farm, actor, p).map(Seen::label).orElse(null)).toList());
        var angles = sides.stream().map(ReadingSkinRepository.SidePhoto::angle).toList();
        if (!SkinSet.allSides(angles)) throw new AppException(ErrorCode.INVALID_INPUT, "A photo of each side of the cow");
        for (int i = 0; i < SkinSet.CLOSE_UPS; i++) {
            if (labels.get(i) == null) continue;
            if (pins.get(i) != null) SkinSet.place(labels.get(i), pins.get(i), angles);
            else if (SkinSet.placed(labels.get(i)))
                throw new AppException(ErrorCode.INVALID_INPUT, "Place each close-up the AI suspects on a side photo");
        }
        // Work sent again, or a re-check, is checked before a scan is saved for it (and again once locked).
        tx.executeWithoutResult(s -> {
            code(farm, r.cattleId());
            signBook.triage(farm, list(r.signs()), r.temperature());
            if (r.taskId() != null) open(farm, r.taskId(), r.cattleId());
            // Part of work done cow by cow (Cập nhật thông số of a lot, Kiểm tra đàn): its cow, still to do.
            if (r.forTaskId() != null) {
                if (r.taskId() != null) throw new AppException(ErrorCode.INVALID_INPUT, "Readings sent again are not part of other work");
                targets.requireOpenFor(farm, r.forTaskId(), r.cattleId());
            }
        });
        var held = new ArrayList<Held>();
        for (UUID p : previews) {
            Held h = scans.saveHeld(farm, p);
            if (!h.cattleId().equals(r.cattleId())) throw new AppException(ErrorCode.INVALID_INPUT, "The scan is of another cow");
            held.add(h);
        }
        // A retry after a lost answer finds its scans already handed in.
        UUID done = held.stream().map(Held::taskId).filter(Objects::nonNull).findFirst().orElse(null);
        if (done != null) return tx.execute(s -> repo.spec(farm, done).orElseThrow(this::notFound));
        if (held.stream().anyMatch(h -> !h.state().equals("PENDING")))
            throw new AppException(ErrorCode.CONFLICT, "This scan is already in the cow's record");
        // The side photos are copied to their permanent keys first, like the scans' images.
        try {
            for (var p : sides) images.promote(p.objectKey(), SkinImages.permanentOf(p.objectKey()));
        } catch (DiagnosisStorageException unavailable) {
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Image storage is temporarily unavailable");
        }
        return tx.execute(s -> guard.execute(farm, false, "POST", "/work-tasks/readings", key, r, Spec.class,
                () -> handIn(farm, r, held, pins, sides)));
    }

    /** The side photos the readings name: four, of this cow, taken by the caller. */
    private List<ReadingSkinRepository.SidePhoto> sidePhotos(UUID farm, UUID actor, ReadingsRequest r) {
        var ids = r.sidePhotoIds() == null ? List.<UUID>of() : r.sidePhotoIds().stream().distinct().toList();
        if (ids.size() != SkinSet.SIDES.size())
            throw new AppException(ErrorCode.INVALID_INPUT, "A photo of each side of the cow");
        return ids.stream().map(id -> skin.sidePhoto(farm, id)
                .filter(p -> p.cattleId().equals(r.cattleId()) && p.takenBy().equals(actor) && p.replacedAt() == null)
                .orElseThrow(this::notFound)).toList();
    }

    private Spec handIn(UUID farm, ReadingsRequest r, List<Held> held, List<SkinSet.Pin> pins,
            List<ReadingSkinRepository.SidePhoto> sides) {
        UUID actor = guard.authorize(farm, false);
        String code = code(farm, r.cattleId());
        LocalDateTime now = clock.now().withNano(0);
        Optional<Recheck> recheck = r.taskId() == null ? Optional.empty() : readings.recheckOf(farm, r.taskId());
        UUID task;
        if (r.taskId() != null) {
            open(farm, r.taskId(), r.cattleId());
            task = r.taskId();
            if (recheck.isPresent()) lifecycle.startForHandIn(farm, task, actor);
        } else {
            Type type = AcceptanceService.typeOf(TYPE);
            task = UUID.randomUUID();
            repo.insertSelfReport(farm, task, actor, tenant.getMembershipId(), type.name() + " · " + code, null, now, now);
            repo.put(farm, task, type.key(), "light", type.evidence());
            repo.event(farm, task, "SELF_REPORT", actor, null, null);
            // The cow's row of the work it is part of is this ticket (checked again under the lock).
            if (r.forTaskId() != null) {
                targets.requireOpenFor(farm, r.forTaskId(), r.cattleId());
                targets.linkReadings(farm, r.forTaskId(), r.cattleId(), task, actor, now);
            }
        }
        String note = blank(r.note());
        var judged = judge(farm, r, held.stream().map(h -> new Scan(h.label(), h.confidence())).toList(), now);
        // The condition (V198): any sign of illness the server sees (fever or warm, a skin the AI suspects, weight lost,
        // a sign ticked or typed) is the condition, not healthy, and Khoẻ never goes with one; with none, Khoẻ is said.
        boolean flagged = !judged.signals().isEmpty();
        if (flagged && Boolean.TRUE.equals(r.healthy()))
            throw new AppException(ErrorCode.INVALID_INPUT, "A cow showing signs of illness is not healthy");
        if (!flagged && !Boolean.TRUE.equals(r.healthy()))
            throw new AppException(ErrorCode.INVALID_INPUT, "Say the cow is healthy or name the signs it shows");
        readings.put(farm, task, r.cattleId(), r.temperature(), r.weightKg(), !flagged, list(r.signs()), trimmed(r.otherSigns()),
                judged.signals(), note, now);
        // A sale run: a cow with nothing wrong goes on the truck now; one showing signs is held back, its readings going
        // the usual way.
        if (r.forTaskId() != null && !flagged) targets.board(farm, r.forTaskId(), r.cattleId(), task, now);
        held.forEach(h -> scans.attach(farm, h.id(), task));
        // Its skin set: sent again, the set taken before is kept as replaced.
        if (r.taskId() != null) skin.replaceSet(farm, task, now);
        for (var p : sides) {
            skin.send(farm, p.id(), task, SkinImages.permanentOf(p.objectKey()));
            images.forgetTemporary(p.objectKey());
        }
        for (int i = 0; i < held.size(); i++) if (pins.get(i) != null) skin.insertCloseUp(farm, held.get(i).id(), task, pins.get(i));

        // A re-check is judged but not chosen for: what it finds settles the work it came from.
        String choice = judged.urgent() && recheck.isEmpty() ? r.choice() : null;
        String reason = blank(r.reason());
        if (judged.urgent() && recheck.isEmpty() && choice == null)
            throw new AppException(ErrorCode.INVALID_INPUT, "Urgent readings are sent now or held with a reason");
        if ("HOLD".equals(choice) && reason == null)
            throw new AppException(ErrorCode.INVALID_INPUT, "Say why the urgent readings are held");
        if ("SEND".equals(choice) && r.separation() == null)
            throw new AppException(ErrorCode.INVALID_INPUT, "Say where the cow was separated");
        Place place = readings.place(farm, r.cattleId()).orElse(new Place(null, false));
        readings.triaged(farm, task, judged.urgent(), judged.signals(), choice, "HOLD".equals(choice) ? reason : null,
                place.barnId());
        String seen = words(farm, judged.signals(), trimmed(r.otherSigns()));
        if ("SEND".equals(choice)) readings.caseOf(farm, task, separate(farm, actor, r.cattleId(), now, r.temperature(),
                list(r.signs()), seen, note, place, r.separation()));
        // Any other sign of illness, strong or weak, is in the book at once too: the case waits for the owner, nothing
        // enters the cow's record before the owner accepts the readings.
        else if (flagged) readings.caseOf(farm, task, cases.heldReadings(farm, r.cattleId(),
                severity(farm, list(r.signs()), r.temperature(), judged.urgent()), now, actor,
                "Cập nhật thông số chờ duyệt: " + line(choice, reason, seen)));
        repo.checks(farm, task, judged.signals().isEmpty() ? List.of()
                : List.of(new Check(judged.urgent() ? "SICK" : "WATCH", "WARN", line(choice, reason, seen))));
        // The photo of where the cow was separated still comes: the work waits for it on its photo step and is handed in
        // after (POST …/hand-in). A cow separated now rings the owner now, not once the photo is up.
        if (r.photos() != null && r.photos() > 0) {
            if ("SEND".equals(choice)) notifications.sick(farm, task, line(choice, null, seen));
            return repo.spec(farm, task).orElseThrow(this::notFound);
        }
        return handedIn(farm, task, actor, note, false);
    }

    /**
     * Hands readings work in and tells the owner, loud when it is urgent. Work that waited for its photos (later) and was
     * sent at once rang the owner when it was sent, so it does not ring again.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    Spec handedIn(UUID farm, UUID task, UUID actor, String note, boolean later) {
        repo.event(farm, task, "HAND_IN", actor, note, List.of());
        Spec result = repo.handIn(farm, task, actor, clock.now().withNano(0), "SUBMITTED");
        var row = readings.find(farm, task).orElse(null);
        if (row != null && row.urgent()) {
            if (!(later && "SEND".equals(row.choice())))
                notifications.sick(farm, task, line(row.choice(), row.reason(), words(farm, row.signals(), row.otherSigns())));
        } else if (!targets.boardedTicket(farm, task)) notifications.handedIn(farm, task, actor);
        // A cow on a sale run's truck rings no one: the run is handed in once, as a whole.
        return result;
    }

    /**
     * The owner accepted the work. Normal readings enter the cow's record as the worker's (+1, once a cow a day); sent
     * urgent ones were written already, so their weight and scans follow (+2); held ones the owner agreed were a false
     * alarm keep their weight and scans but no temperature or signs (0). An accepted re-check settles its work.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    void accepted(UUID farm, UUID task, UUID by) {
        scans.decide(farm, task, true);
        var row = readings.find(farm, task).orElse(null);
        if (row == null || !readings.decide(farm, task, "ACCEPTED")) return;
        UUID worker = repo.task(farm, task).map(AcceptanceRepository.TaskRef::assignee).orElse(null);
        var recheck = readings.recheckOf(farm, task);
        boolean sickNow = recheck.isPresent() && row.urgent();
        if (sickNow) {
            // The re-check found the cow sick: it is separated now, as urgent readings sent at once would have.
            Place place = readings.place(farm, row.cattleId()).orElse(new Place(null, false));
            separate(farm, by, row.cattleId(), row.measuredAt(), row.temperature(), row.signs(),
                    words(farm, row.signals(), row.otherSigns()), row.note(), place, null);
        } else if (row.choice() == null) {
            health.acceptedReading(farm, by, row.cattleId(), row.measuredAt(), row.temperature(), row.healthy(), row.signs(),
                    row.otherSigns(), row.note(), "Cập nhật thông số");
            // The case the readings opened or joined, waiting: the owner has confirmed the cow is not well.
            if (row.caseId() != null) cases.confirmed(farm, row.caseId(), by, clock.now().withNano(0), "Chủ trại duyệt phiếu thông số");
        } else if ("HOLD".equals(row.choice()) && row.caseId() != null) {
            // The owner agrees the held readings were a false alarm: the case they opened is closed as not sick.
            cases.dismissed(farm, row.caseId(), by, clock.now().withNano(0), "Chủ trại đồng ý: báo nhầm");
        }
        weighIns.weighIn(farm, row.cattleId(), by, row.measuredAt(), row.weightKg(), "Cập nhật thông số");

        var day = row.measuredAt().toLocalDate();
        if (recheck.isPresent()) settle(farm, recheck.get(), sickNow, by);
        else if ("SEND".equals(row.choice())) {
            points.add(farm, worker, task, row.cattleId(), WorkerPointsService.URGENT_CONFIRMED, 2, "Báo khẩn đúng", day);
            // Accepting is the owner's decision on the case it opened: from "chờ quyết" to being handled.
            if (row.caseId() != null) cases.confirmed(farm, row.caseId(), by, clock.now().withNano(0));
        }
        else if (row.choice() == null)
            points.add(farm, worker, task, row.cattleId(), WorkerPointsService.READINGS_OK, 1, "Cập nhật thông số được duyệt", day);
    }

    /**
     * The owner refused the work. Its readings and scans never enter the record. Urgent work is not sent again: refused
     * readings sent at once move the cow home and close the case they opened; held readings the owner disagreed with
     * cost the worker two points now. Either hands out a re-check, after this decision is saved.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    void returned(UUID farm, UUID task, UUID owner, String note) {
        scans.decide(farm, task, false);
        var row = readings.find(farm, task).orElse(null);
        readings.decide(farm, task, "REJECTED");
        // Refused plain readings leave no case waiting for nothing: the one they opened is closed as not sick (a case the
        // owner took up since is left as it is).
        if (row != null && row.choice() == null && row.caseId() != null)
            cases.dismissed(farm, row.caseId(), owner, clock.now().withNano(0), note == null ? "Chủ trại bác phiếu thông số" : note);
        if (row == null || row.choice() == null) return;
        UUID worker = repo.task(farm, task).map(AcceptanceRepository.TaskRef::assignee).orElse(null);
        LocalDateTime now = clock.now().withNano(0);
        if (row.choice().equals("SEND")) {
            var place = readings.place(farm, row.cattleId());
            // Taken out to an isolation barn or an empty one: back to the barn it stood in.
            if (row.homeBarnId() != null && place.map(Place::barnId).filter(b -> !b.equals(row.homeBarnId())).isPresent())
                isolation.release(farm, row.cattleId(), row.homeBarnId(), owner, now, "Chủ trại bác phiếu khẩn");
            if (row.caseId() != null) cases.dismissed(farm, row.caseId(), owner, now, note == null ? "Chủ trại bác phiếu khẩn" : note);
        } else {
            points.add(farm, worker, task, row.cattleId(), WorkerPointsService.HELD_WRONG, -2, "Không gửi phiếu khẩn, chủ trại không đồng ý",
                    row.measuredAt().toLocalDate());
        }
        rechecks.handOutAfterCommit(farm, task, row.cattleId(), worker);
    }

    /**
     * An accepted re-check settles the work it came from: a cow sick after all gives the worker who sent it at once their
     * two points; a cow found healthy gives back the two points a worker who held it lost. A cow sick after being held
     * keeps the loss, and is separated now.
     */
    private void settle(UUID farm, Recheck recheck, boolean sick, UUID by) {
        if (!readings.settle(farm, recheck.task(), sick ? "SICK" : "HEALTHY")) return;
        var origin = readings.find(farm, recheck.origin()).orElse(null);
        if (origin == null || origin.choice() == null) return;
        UUID worker = repo.task(farm, recheck.origin()).map(AcceptanceRepository.TaskRef::assignee).orElse(null);
        var day = clock.now().toLocalDate();
        if (origin.choice().equals("SEND") && sick)
            points.add(farm, worker, recheck.origin(), origin.cattleId(), WorkerPointsService.RECHECK_CONFIRMED, 2,
                    "Kiểm tra lại xác nhận báo khẩn đúng", day);
        // Held readings the owner disagreed with kept their case open; the cow found healthy closes it as not sick.
        if (origin.choice().equals("HOLD") && !sick && origin.caseId() != null)
            cases.dismissed(farm, origin.caseId(), by, clock.now().withNano(0), "Kiểm tra lại: bò khoẻ");
        if (origin.choice().equals("HOLD") && !sick)
            points.reverse(farm, worker, recheck.origin(), origin.cattleId(), WorkerPointsService.HELD_WRONG,
                    WorkerPointsService.HELD_REVERSED, 2, "Kiểm tra lại: bò khoẻ, hoàn điểm", day);
    }

    /**
     * Separates a cow that looks sick and opens its case. Not at all when it stands in an isolation barn already; else
     * where the worker took it before sending (chosen): into an isolation barn with room or an empty barn (it keeps its
     * lot), or apart in place. With nothing chosen (a re-check found it sick), into an isolation barn with room, else in
     * place. Returns the case.
     */
    private UUID separate(UUID farm, UUID actor, UUID cattle, LocalDateTime at, BigDecimal temperature, List<String> signs,
                          String seen, String note, Place place, ReadingsSeparation chosen) {
        UUID barn;
        if (place.isolation()) barn = null;
        else if (chosen == null) barn = readings.isolationBarn(farm).orElse(null);
        else if (chosen.mode().equals("IN_PLACE")) barn = null;
        else if (chosen.toBarnId() == null || chosen.toBarnId().equals(place.barnId()))
            throw new AppException(ErrorCode.INVALID_INPUT, "Name the barn the cow was taken to");
        else barn = chosen.toBarnId();
        String separation = place.isolation() ? null : barn == null ? "IN_PLACE" : "MOVED";
        return health.urgentReading(farm, actor, cattle, at, temperature, signs, seen.isEmpty() ? "khẩn" : seen, note,
                separation, barn);
    }

    /** A cow's readings ticket (its readings kept), apart from Cập nhật thông số of some cows or a lot. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean isTicket(UUID farm, UUID task) {
        return readings.find(farm, task).isPresent();
    }

    /** The readings as the owner reviews them, and as the worker sees their work. */
    @Transactional(readOnly = true)
    public Readings of(UUID farm, UUID task) {
        guard.authorize(farm, false);
        repo.task(farm, task).orElseThrow(this::notFound);
        var row = readings.find(farm, task).orElse(null);
        var all = scans.allForTask(farm, task);
        var recheck = readings.recheckOf(farm, task);
        if (row == null && all.isEmpty() && recheck.isEmpty()) throw notFound();
        UUID cattle = row != null ? row.cattleId() : !all.isEmpty() ? all.getFirst().cattleId() : recheck.get().cattleId();
        String code = repo.cattleCode(farm, cattle);
        var pins = skin.pins(farm, task);
        List<SkinScan> scanned = all.stream().map(h -> {
            var pin = pins.get(h.id());
            return new SkinScan(h.id(), h.cattleId(), code, h.label(), h.diseaseName(), h.confidence(), h.analyzedAt(), h.state(),
                    pin == null ? null : pin.side(), pin == null ? null : pin.x(), pin == null ? null : pin.y());
        }).toList();
        var sides = skin.currentSides(farm, task).stream().map(ReadingSidePhotoService::view).toList();
        SkinScan worst = scanned.stream().filter(s -> "LSD".equals(s.label()))
                .max((a, b) -> a.confidence().compareTo(b.confidence()))
                .orElse(scanned.isEmpty() ? null : scanned.getLast());
        UUID recheckOf = recheck.map(Recheck::origin).orElse(null);
        String outcome = recheck.map(Recheck::outcome).orElse(null);
        UUID recheckTask = readings.recheckFor(farm, task).map(Recheck::task).orElse(null);
        if (row == null) return new Readings(cattle, code, null, null, null, null, List.of(), List.of(), List.of(), null, null,
                worst == null ? null : worst.state(), worst, "NORMAL", List.of(), null, null, scanned, recheckOf, recheckTask, outcome,
                null, sides);
        var lookup = signBook.lookup(farm);
        List<String> labels = row.signs().stream().map(c -> { var sign = lookup.apply(c); return sign == null ? c : sign.label(); }).toList();
        return new Readings(cattle, code, row.temperature(), row.weightKg(),
                readings.weightBefore(farm, cattle, row.measuredAt()), row.healthy(), row.signs(), labels, row.otherSigns(), row.note(),
                row.measuredAt(), row.state(), worst, row.urgency(), row.signals(), row.choice(), row.reason(), scanned,
                recheckOf, recheckTask, outcome, row.caseId() == null ? null : readings.separated(farm, row.caseId()).orElse(null),
                sides);
    }

    private ReadingsTriage.Result judge(UUID farm, ReadingsRequest r, List<Scan> seen, LocalDateTime at) {
        BigDecimal before = r.weightKg() == null ? null : readings.weightBefore(farm, r.cattleId(), at);
        return triage.triage(r.temperature(), r.weightKg(), before, list(r.signs()), trimmed(r.otherSigns()).isEmpty() ? 0
                : trimmed(r.otherSigns()).size(), seen, signBook.lookup(farm));
    }

    /** The signals in the owner's words: "Sốt cao 40,1 °C · Ủ rũ, đứng một chỗ · AI nghi viêm da nổi cục 87%". */
    private String words(UUID farm, List<Signal> signals, List<String> otherSigns) {
        var lookup = signBook.lookup(farm);
        var out = new ArrayList<String>();
        var signs = new ArrayList<String>();
        for (Signal s : signals) {
            switch (s.key()) {
                case "FEVER" -> out.add((isHighFever(s.value()) ? "Sốt cao " : "Sốt ") + comma(s.value()) + " °C");
                case "AI" -> out.add((s.strength().equals("STRONG") ? "AI nghi viêm da nổi cục " : "AI hơi nghi viêm da ") + s.value() + "%");
                case "SIGN" -> { var sign = lookup.apply(s.value()); signs.add(sign == null ? s.value() : sign.label()); }
                case "OTHER_SIGN" -> signs.addAll(otherSigns);
                case "WEIGHT_DROP" -> out.add("Sụt " + comma(s.value()) + " kg");
                default -> { }
            }
        }
        // What was seen comes right after the temperature, before the AI and the weight.
        boolean temperature = signals.stream().anyMatch(s -> s.key().equals("FEVER"));
        if (!signs.isEmpty()) out.add(temperature ? 1 : 0, String.join(", ", signs));
        return String.join(" · ", out);
    }

    private static boolean isHighFever(String value) {
        try {
            return value != null && new BigDecimal(value).compareTo(ReadingsTriage.HIGH_FEVER_AT) >= 0;
        } catch (NumberFormatException ignored) {
            return false;
        }
    }

    /**
     * How bad the readings are for the book: by the signs and temperature; with neither but some other sign of illness
     * (a skin the AI suspects, weight lost), moderate when urgent, else mild.
     */
    private String severity(UUID farm, List<String> signs, BigDecimal temperature, boolean urgent) {
        var triage = signBook.triage(farm, signs, temperature);
        return triage.level().equals("NOTE") ? urgent ? "MODERATE" : "MILD" : triage.severity();
    }

    /** The owner's line for urgent work: what was sent at once, or held and why. */
    private static String line(String choice, String reason, String seen) {
        if ("SEND".equals(choice)) return "Khẩn, đã tách: " + seen;
        if ("HOLD".equals(choice)) return "Khẩn, không gửi (" + reason + "): " + seen;
        return seen;
    }

    private String code(UUID farm, UUID cattle) {
        return readings.activeCode(farm, cattle).orElseThrow(this::notFound);
    }

    /**
     * The caller's readings work for this cow that takes readings now: a re-check given to them and not handed in yet,
     * or their own normal readings work the owner sent back. Urgent work is settled by a re-check, never sent again.
     */
    private void open(UUID farm, UUID task, UUID cattle) {
        var ref = repo.task(farm, task).orElseThrow(this::notFound);
        if (!ref.doneBy(tenant.getMembershipId())) throw notFound();
        Spec spec = repo.spec(farm, task).orElseThrow(this::notFound);
        var recheck = readings.recheckOf(farm, task);
        if (recheck.isPresent()) {
            if (!recheck.get().cattleId().equals(cattle)) throw new AppException(ErrorCode.INVALID_INPUT, "The work is about another cow");
            String state = spec.review().state();
            if (state.equals("SUBMITTED") || state.equals("ACCEPTED")
                    || !(ref.status().equals("PLANNED") || ref.status().equals("IN_PROGRESS")))
                throw new AppException(ErrorCode.CONFLICT, "This re-check is done");
            return;
        }
        var row = readings.find(farm, task);
        // A cow's ticket, sent back; work done cow by cow is not one.
        if (!spec.taskType().equals(TYPE) || row.isEmpty() || !spec.review().state().equals("RETURNED"))
            throw new AppException(ErrorCode.CONFLICT, "Only returned readings work is sent again");
        if (row.map(Row::choice).isPresent())
            throw new AppException(ErrorCode.CONFLICT, "Urgent readings are settled by a re-check, not sent again");
        if (!row.get().cattleId().equals(cattle)) throw new AppException(ErrorCode.INVALID_INPUT, "The work is about another cow");
    }

    /** The AI scans of the close-ups, each once. */
    private static List<UUID> previews(ReadingsRequest r) {
        var all = new LinkedHashSet<UUID>();
        if (r.closeUps() != null) r.closeUps().forEach(c -> all.add(c.previewId()));
        return List.copyOf(all);
    }

    private static String blank(String v) { return v == null || v.isBlank() ? null : v.strip(); }

    private static String comma(String v) { return v.replace('.', ','); }

    private static List<String> list(List<String> v) { return v == null ? List.of() : v; }

    private static List<String> trimmed(List<String> v) {
        return list(v).stream().map(String::strip).filter(s -> !s.isEmpty()).distinct().toList();
    }

    private AppException notFound() { return new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found in selected farm"); }
}
