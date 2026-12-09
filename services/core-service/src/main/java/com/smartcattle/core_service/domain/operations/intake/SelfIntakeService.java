package com.smartcattle.core_service.domain.operations.intake;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.catalog.api.LotOpening;
import com.smartcattle.core_service.domain.cattle.api.CattleAdmissions;
import com.smartcattle.core_service.domain.cattle.api.EarTagStock;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.CreateCattleRequest;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.Sex;
import com.smartcattle.core_service.domain.operations.acceptance.ReadingsTriage;
import com.smartcattle.core_service.domain.operations.careplan.LotKeeperService;
import com.smartcattle.core_service.domain.operations.health.HealthService;
import com.smartcattle.core_service.domain.operations.healthcase.HealthSignBook;
import com.smartcattle.core_service.domain.operations.intake.IntakeOrderDtos.SelfCow;
import com.smartcattle.core_service.domain.operations.intake.IntakeOrderDtos.SelfIntakeRequest;
import com.smartcattle.core_service.domain.operations.intake.IntakeOrderDtos.SelfIntakeResult;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Owner self-intake (Tự nhập, đợt 1a): enters 1–50 cows directly from the seller's sheet in one transaction.
 * Opens a new barn if requested, starts a new lot on the empty barns, admits each cow, and writes initial readings.
 */
@Service
@RequiredArgsConstructor
public class SelfIntakeService {
    private static final UUID NO_LOT = new UUID(0L, 0L);

    private final FarmCommandGuard guard;
    private final IntakeOrderRepository repo;
    private final EarTagStock tags;
    private final LotOpening lots;
    private final IntakeLots intakeLots;
    private final CattleAdmissions cattle;
    private final ReadingsTriage triage;
    private final HealthSignBook signBook;
    private final HealthService health;
    private final LotKeeperService keepers;
    private final LotDocumentService documents;
    private final OperationsClock clock;

    private record PreparedCow(int index, SelfCow raw, String code, List<String> signs, List<String> others,
            List<ReadingsTriage.Signal> signals, Boolean healthy) { }

    @Transactional
    public SelfIntakeResult enter(UUID farm, String key, SelfIntakeRequest r) {
        return guard.execute(farm, true, "POST", "/intake-orders/self", key, r, SelfIntakeResult.class, () -> {
            UUID actor = guard.authorize(farm, true);
            LocalDateTime now = clock.now();
            LocalDate today = now.toLocalDate();

            // 1. Normalize ear tags and reject duplicates on the later row.
            var normalized = new ArrayList<String>(r.cows().size());
            var seenCodes = new HashSet<String>();
            var stockCodes = new ArrayList<String>();
            var ownCodes = new ArrayList<String>();
            for (int i = 0; i < r.cows().size(); i++) {
                SelfCow c = r.cows().get(i);
                String code = "ON_COW".equals(c.tagSource())
                        ? c.earTagCode().strip().toUpperCase(Locale.ROOT)
                        : c.earTagCode().strip();
                if (!seenCodes.add(code)) throw invalid(row(i, "earTagCode", "Each ear tag is named once"));
                normalized.add(code);
                if ("STOCK".equals(c.tagSource())) stockCodes.add(code);
                else ownCodes.add(code);
            }

            // 2. Check STOCK tags are FREE.
            var notFree = new HashSet<>(tags.notFree(farm, stockCodes));
            if (!notFree.isEmpty()) {
                for (int i = 0; i < r.cows().size(); i++) {
                    if ("STOCK".equals(r.cows().get(i).tagSource()) && notFree.contains(normalized.get(i))) {
                        throw conflict(row(i, "earTagCode", "Ear tag not free in the stock"));
                    }
                }
            }

            // 3. Check ON_COW tags are unknown to the farm and not on any open intake.
            var known = new HashSet<>(tags.known(farm, ownCodes));
            if (!known.isEmpty()) {
                for (int i = 0; i < r.cows().size(); i++) {
                    if ("ON_COW".equals(r.cows().get(i).tagSource()) && known.contains(normalized.get(i))) {
                        throw conflict(row(i, "earTagCode", "Ear tag the farm already has"));
                    }
                }
            }
            var coming = new HashSet<>(repo.onOpenIntakes(farm, ownCodes));
            if (!coming.isEmpty()) {
                for (int i = 0; i < r.cows().size(); i++) {
                    if ("ON_COW".equals(r.cows().get(i).tagSource()) && coming.contains(normalized.get(i))) {
                        throw conflict(row(i, "earTagCode", "Ear tag on another intake"));
                    }
                }
            }

            if (r.careTemplateId() != null) {
                repo.templateName(farm, r.careTemplateId()).orElseThrow(() -> invalid("Unknown care method"));
            }

            // 4. Check existing lot barns (active, non-isolation, completely empty).
            var barnIds = new ArrayList<UUID>(List.of(r.barnId()));
            if (r.moreBarnIds() != null) barnIds.addAll(r.moreBarnIds());
            if (barnIds.stream().distinct().count() != barnIds.size()) throw invalid("barnId: Each barn is named once");
            var barnNames = new ArrayList<String>();
            for (UUID b : barnIds) {
                barnNames.add(repo.lotBarn(farm, b)
                        .orElseThrow(() -> invalid("barnId: The cows go into a barn in use, not an isolation barn")));
                if (!repo.empty(farm, b)) {
                    throw conflict("barnId: Cows come in only into an empty barn: one barn holds one lot");
                }
            }

            // 5. Evaluate each cow's condition & signals, and validate isolation barn choices.
            var lookup = signBook.lookup(farm);
            var prepared = new ArrayList<PreparedCow>(r.cows().size());
            Map<UUID, Integer> isoFree = new HashMap<>();
            for (int i = 0; i < r.cows().size(); i++) {
                final int idx = i;
                SelfCow c = r.cows().get(i);
                var signs = c.signs() == null ? List.<String>of() : c.signs().stream().distinct().toList();
                var others = c.otherSigns() == null ? List.<String>of()
                        : c.otherSigns().stream().map(String::strip).distinct().toList();
                try {
                    signBook.triage(farm, signs, c.temperature());
                } catch (AppException e) {
                    throw invalid(row(idx, "healthy", e.getMessage()));
                }
                var signals = triage.triage(c.temperature(), null, null, signs, others.size(), List.of(), lookup).signals();
                if (Boolean.TRUE.equals(c.healthy()) && !signals.isEmpty()) {
                    throw invalid(row(idx, "healthy", "A cow showing signs of illness is not healthy"));
                }
                if (Boolean.FALSE.equals(c.healthy())) {
                    throw invalid(row(idx, "healthy", "Not healthy is told by the signs the cow shows"));
                }
                Boolean storedHealthy = !signals.isEmpty() ? Boolean.FALSE
                        : (Boolean.TRUE.equals(c.healthy()) ? Boolean.TRUE : null);

                if (c.isolationBarnId() != null) {
                    if (signals.isEmpty()) {
                        throw invalid(row(idx, "isolationBarnId", "Only a cow showing signs goes into isolation"));
                    }
                    UUID iso = c.isolationBarnId();
                    repo.isolationBarn(farm, iso)
                            .orElseThrow(() -> invalid(row(idx, "isolationBarnId", "Choose an active isolation barn")));
                    int left = isoFree.computeIfAbsent(iso, b -> Math.max(0, repo.free(farm, b)));
                    if (left <= 0) {
                        throw invalid(row(idx, "isolationBarnId", "The isolation barn has no free place"));
                    }
                    isoFree.put(iso, left - 1);
                }
                prepared.add(new PreparedCow(idx, c, normalized.get(idx), signs, others, signals, storedHealthy));
            }

            // 7 (checked before creating new barn). Validate keepers.
            var keeperIds = r.keeperMembershipIds() == null ? List.<UUID>of()
                    : r.keeperMembershipIds().stream().distinct().toList();
            if (r.keeperMembershipIds() != null && keeperIds.size() != r.keeperMembershipIds().size()) {
                throw invalid("keeperMembershipIds: Each keeper is named once");
            }
            if (!keeperIds.isEmpty()) {
                if (repo.fieldWorkers(farm, keeperIds) != keeperIds.size()) {
                    throw invalid("keeperMembershipIds: Keepers are the farm's active field workers");
                }
                if (keepers.free(farm, NO_LOT, keeperIds, today).size() != keeperIds.size()) {
                    throw invalid("keeperMembershipIds: Already keeps another running lot");
                }
            }

            // 6. Allocate places for non-isolation cows; open new barn only after steps 1-5 pass.
            int lotNeed = (int) prepared.stream().filter(p -> p.raw().isolationBarnId() == null).count();
            int existingFree = 0;
            for (UUID b : barnIds) existingFree += Math.max(0, repo.free(farm, b));
            if (r.newBarn() != null) {
                if (existingFree >= lotNeed) {
                    throw invalid("newBarn: Every barn named takes some of the cows");
                }
                if (existingFree + r.newBarn().capacity() < lotNeed) {
                    throw conflict("barnId: The barns have " + (existingFree + r.newBarn().capacity()) + " free places");
                }
                String newName = r.newBarn().name().strip();
                barnIds.add(lots.openBarn(farm, newName, r.newBarn().capacity()));
                barnNames.add(newName);
            } else if (existingFree < lotNeed) {
                throw conflict("barnId: The barns have " + existingFree + " free places");
            }

            var lotPlaces = new ArrayList<UUID>(lotNeed);
            for (UUID b : barnIds) {
                int free = Math.max(0, repo.free(farm, b));
                for (int i = 0; i < free && lotPlaces.size() < lotNeed; i++) lotPlaces.add(b);
            }
            if (barnIds.size() > 1 && lotPlaces.lastIndexOf(barnIds.get(barnIds.size() - 1)) < 0) {
                throw invalid("barnId: Every barn named takes some of the cows");
            }

            // 8. Record the self-entered order and open the lot across the non-isolation barns.
            UUID orderId = repo.insertSelf(farm, r, actor);
            String breed = r.breed().strip();
            UUID lotId = intakeLots.open(farm, breed, r.careTemplateId(), r.barnId(), today, keeperIds);
            for (int i = 1; i < barnIds.size(); i++) lots.addBarn(farm, lotId, barnIds.get(i));
            String lotName = IntakeOrderRepository.newLotName(breed, today);

            // 9. Admit each cow, write its intake line, and write an initial health record if measured.
            Sex sex = r.sex() == null ? Sex.MALE : Sex.valueOf(r.sex());
            String source = r.source() == null || r.source().isBlank() ? "Nhập bò" : r.source().strip();
            int placeCursor = 0;
            int withoutTemperature = 0;
            int withoutCondition = 0;
            for (PreparedCow p : prepared) {
                SelfCow c = p.raw();
                UUID barn = c.isolationBarnId() != null ? c.isolationBarnId() : lotPlaces.get(placeCursor++);
                String initialHealth = Boolean.TRUE.equals(p.healthy()) ? "Khoẻ"
                        : Boolean.FALSE.equals(p.healthy()) ? "Có triệu chứng" : "Chưa khám";
                UUID cowId = cattle.admit(farm, actor, new CreateCattleRequest(p.code(), breed, sex, null,
                        r.ageMonths(), source, today, r.pricePerHead(), c.weightKg(), initialHealth, barn, lotId, null));
                repo.insertSelfLine(farm, orderId, p.index(), p.code(), c.tagSource(), c, p.healthy(), p.signals(),
                        barn, actor, now, cowId);
                if (c.temperature() != null || p.healthy() != null) {
                    health.acceptedReading(farm, actor, cowId, now, c.temperature(), p.healthy(), p.signs(), p.others(),
                            null, "Khám lúc nhập");
                }
                if (c.temperature() == null) withoutTemperature++;
                if (p.healthy() == null) withoutCondition++;
            }

            if (r.documents() != null && !r.documents().isEmpty()) {
                documents.attachFromDraft(farm, actor, orderId, null, lotId, r.documentDraftId(), r.documents());
            }

            return new SelfIntakeResult(orderId, lotId, lotName, prepared.size(), List.copyOf(barnNames),
                    withoutTemperature, withoutCondition);
        });
    }

    private static String row(int i, String field, String text) {
        return "cows[" + i + "]." + field + ": " + text;
    }

    private static AppException invalid(String message) { return new AppException(ErrorCode.INVALID_INPUT, message); }
    private static AppException conflict(String message) { return new AppException(ErrorCode.CONFLICT, message); }
}
