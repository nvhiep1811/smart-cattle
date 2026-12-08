package com.smartcattle.core_service.domain.operations.intake;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.catalog.api.LotOpening;
import com.smartcattle.core_service.domain.cattle.api.CattleAdmissions;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.CreateCattleRequest;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.Sex;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceService;
import com.smartcattle.core_service.domain.operations.health.HealthService;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Nhập bò, handed in and accepted. Handing in needs every cow recorded and scanned. Accepting brings the cows into the
 * herd: each into its barn (the order's, or isolation for one that was not well) and the barn's lot, a new lot when the
 * barn stood empty (with the order's care method and the people of the intake as its keepers), its weight as the intake
 * weight and its temperature and signs as its first health record, which opens a case for a cow that showed signs.
 */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class IntakeAcceptance {
    private final IntakeOrderRepository repo;
    private final CattleAdmissions cattle;
    private final HealthService health;
    private final LotOpening lots;
    private final IntakeLots intakeLots;
    private final AcceptanceService acceptance;
    private final LotDocumentRepository documents;

    public void requireComplete(UUID farm, UUID task) {
        int[] gaps = repo.gaps(farm, task);
        if (gaps[2] > 0) throw new AppException(ErrorCode.INVALID_INPUT, gaps[2] + " cows of the intake have no ear tag number yet");
        if (gaps[0] > 0) throw new AppException(ErrorCode.INVALID_INPUT, gaps[0] + " cows of the intake are not recorded yet");
        if (gaps[1] > 0) throw new AppException(ErrorCode.INVALID_INPUT, gaps[1] + " cows of the intake have no whole skin set: a photo of each side and two AI close-ups");
    }

    public void accepted(UUID farm, UUID task, UUID owner) {
        var head = repo.head(farm, task).orElse(null);
        if (head == null) return;
        var lines = repo.pending(farm, task).stream().filter(l -> l.cattleId() == null).toList();
        if (lines.isEmpty()) return;
        // The price is each cow's purchase in the lot's profit: never made up (an intake given before it was required).
        if (head.pricePerHead() == null)
            throw new AppException(ErrorCode.INVALID_INPUT, "The intake has no price per head; call it off and give it again with one");
        // The age the owner gave is each cow's estimated age: never made up either.
        if (head.ageMonths() == null)
            throw new AppException(ErrorCode.INVALID_INPUT, "The intake has no age; call it off and give it again with one");
        LocalDate day = lines.stream().map(IntakeOrderRepository.Pending::recordedAt).filter(Objects::nonNull)
                .min(Comparator.naturalOrder()).map(LocalDateTime::toLocalDate).orElseThrow();
        UUID lot = repo.runningLot(farm, head.barnId()).map(m -> (UUID) m.get("id")).orElseGet(() -> {
            var ref = acceptance.taskRef(farm, task).orElseThrow();
            var people = new ArrayList<UUID>();
            people.add(ref.assignee());
            people.addAll(ref.helpers());
            return intakeLots.open(farm, head.breed(), head.careTemplateId(), head.barnId(), day, people);
        });
        // A small barn: the other barns its cows went into join the same lot (a barn holds one lot).
        for (UUID barn : repo.lineBarns(farm, head.id()))
            if (!barn.equals(head.barnId())) lots.addBarn(farm, lot, barn);
        // The purchase papers kept with the intake are the lot's (tủ hồ sơ).
        documents.toLot(farm, task, lot);
        Sex sex = head.sex() == null ? Sex.MALE : Sex.valueOf(head.sex());
        for (var line : lines) {
            UUID barn = line.barnId() == null ? head.barnId() : line.barnId();
            UUID cow = cattle.admit(farm, owner, new CreateCattleRequest(line.earTagCode(), head.breed(), sex, null,
                    head.ageMonths(),
                    head.source() == null ? "Nhập bò" : head.source(), day,
                    head.pricePerHead(), line.weightKg(),
                    line.healthy() ? "Khoẻ" : "Có triệu chứng", barn, lot, null));
            repo.admitted(farm, line.id(), cow);
            health.intakeReading(farm, line.recordedBy() == null ? owner : line.recordedBy(), cow, line.recordedAt(),
                    line.temperature(), line.healthy(), line.signs(), line.otherSigns());
        }
    }
}
