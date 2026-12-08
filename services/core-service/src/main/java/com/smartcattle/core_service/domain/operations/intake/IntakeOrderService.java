package com.smartcattle.core_service.domain.operations.intake;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.domain.catalog.api.LotOpening;
import com.smartcattle.core_service.domain.cattle.api.EarTagStock;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceService;
import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import com.smartcattle.core_service.domain.operations.intake.IntakeOrderDtos.CreateRequest;
import com.smartcattle.core_service.domain.operations.intake.IntakeOrderDtos.Order;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos;
import com.smartcattle.core_service.domain.operations.work.WorkTaskLifecycleService;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Nhập bò, the owner's part: an intake given as one work task ("Nhập 10 bò Brahman lai"), one line per cow: a free ear
 * tag of the stock (held for it until done or called off) or the tag the cow arrives with (new to the farm, its number
 * known now or read off the cow on arrival), each with the barn suggested. The people doing it weigh each cow,
 * take its temperature, mark it healthy or the signs it shows and choose its barn; the owner checks it against the order.
 */
@Service
@RequiredArgsConstructor
public class IntakeOrderService {
    private final FarmCommandGuard guard;
    private final TenantContext tenant;
    private final IntakeOrderRepository repo;
    private final EarTagStock tags;
    private final LotOpening lots;
    private final WorkTaskLifecycleService work;
    private final AcceptanceService acceptance;
    private final LotDocumentService documents;

    @Transactional
    public Order create(UUID farm, String key, CreateRequest r) {
        return guard.execute(farm, true, "POST", "/intake-orders", key, r, Order.class, () -> {
            UUID actor = guard.authorize(farm, true);
            var stock = (r.earTagCodes() == null ? List.<String>of() : r.earTagCodes()).stream().map(String::strip).toList();
            var own = (r.ownTagCodes() == null ? List.<String>of() : r.ownTagCodes()).stream()
                    .map(c -> c.strip().toUpperCase(Locale.ROOT)).toList();
            int unknown = r.ownTagsUnknown() == null ? 0 : r.ownTagsUnknown();
            int head = stock.size() + own.size() + unknown;
            if (head < 1 || head > 50) throw invalid("An intake brings 1 to 50 cows");
            var codes = new ArrayList<>(stock);
            codes.addAll(own);
            if (codes.stream().distinct().count() != codes.size()) throw invalid("Each ear tag is named once");
            var taken = tags.notFree(farm, stock);
            if (!taken.isEmpty()) throw new AppException(ErrorCode.CONFLICT, "Ear tags not free in the stock: " + String.join(", ", taken));
            // A tag a cow arrives with is new to the farm: not a tag of its stock, of a cow it has or had, or of another intake.
            var known = tags.known(farm, own);
            if (!known.isEmpty()) throw new AppException(ErrorCode.CONFLICT, "Ear tags the farm already has: " + String.join(", ", known));
            var coming = repo.onOpenIntakes(farm, own);
            if (!coming.isEmpty()) throw new AppException(ErrorCode.CONFLICT, "Ear tags on another intake: " + String.join(", ", coming));
            String method = r.careTemplateId() == null ? null
                    : repo.templateName(farm, r.careTemplateId()).orElseThrow(() -> invalid("Unknown care method"));
            // One lot, as many empty barns as it needs (a barn holds one lot): the cows fill them in the order given.
            var barnIds = new ArrayList<UUID>(List.of(r.barnId()));
            if (r.moreBarnIds() != null) barnIds.addAll(r.moreBarnIds());
            if (barnIds.stream().distinct().count() != barnIds.size()) throw invalid("Each barn is named once");
            var names = new ArrayList<String>();
            for (UUID b : barnIds) {
                names.add(repo.lotBarn(farm, b).orElseThrow(() -> invalid("The cows go into a barn in use, not an isolation barn")));
                if (!repo.empty(farm, b))
                    throw new AppException(ErrorCode.CONFLICT, "Cows come in only into an empty barn: one barn holds one lot");
            }
            if (r.newBarn() != null) {
                String newName = r.newBarn().name().strip();
                barnIds.add(lots.openBarn(farm, newName, r.newBarn().capacity()));
                names.add(newName);
            }
            var places = new ArrayList<UUID>();
            for (UUID b : barnIds) {
                int free = Math.max(0, repo.free(farm, b));
                for (int i = 0; i < free && places.size() < head; i++) places.add(b);
            }
            if (places.size() < head)
                throw new AppException(ErrorCode.CONFLICT, "The barns have " + places.size() + " free places");
            if (barnIds.size() > 1 && places.lastIndexOf(barnIds.get(barnIds.size() - 1)) < 0)
                throw invalid("Every barn named takes some of the cows");
            String barn = String.join(", ", names);
            var helpers = r.helperMembershipIds() == null ? List.<UUID>of() : r.helperMembershipIds().stream().distinct().toList();
            if (helpers.contains(r.assignedMembershipId()) || repo.fieldWorkers(farm, helpers) != helpers.size())
                throw invalid("The second person is another of the farm's field workers");
            if (!r.busyUntil().isAfter(r.scheduledAt())) throw invalid("busyUntil is after scheduledAt");

            String title = "Nhập " + head + " bò " + r.breed().strip();
            var about = new ArrayList<String>();
            if (r.source() != null && !r.source().isBlank()) about.add(r.source().strip());
            about.add(barn);
            if (method != null) about.add(method);
            var task = work.create(farm, "intake:" + key, new WorkTaskDtos.CreateRequest(title,
                    about.isEmpty() ? null : String.join(" · ", about), r.scheduledAt(),
                    r.dueAt() == null ? r.busyUntil() : r.dueAt(), Priority.NORMAL, r.assignedMembershipId(), r.busyUntil()));
            acceptance.attachIntake(farm, task.id(), helpers);
            UUID orderId = repo.insert(farm, task.id(), r, stock, own, unknown, places, actor);
            if (r.documents() != null && !r.documents().isEmpty()) {
                documents.attachFromDraft(farm, actor, orderId, task.id(), null, r.documentDraftId(), r.documents());
            }
            return repo.byTask(farm, task.id()).orElseThrow();
        });
    }

    /** The owner, or the people doing the task. */
    @Transactional(readOnly = true)
    public Order forTask(UUID farm, UUID task) {
        guard.authorize(farm, false);
        var ref = acceptance.taskRef(farm, task).orElseThrow(IntakeOrderService::notFound);
        if (tenant.getRole() != FarmRole.FARM_OWNER && !ref.doneBy(tenant.getMembershipId())) throw notFound();
        return repo.byTask(farm, task).orElseThrow(IntakeOrderService::notFound);
    }

    private static AppException invalid(String message) { return new AppException(ErrorCode.INVALID_INPUT, message); }
    private static AppException notFound() { return new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found in selected farm"); }
}
