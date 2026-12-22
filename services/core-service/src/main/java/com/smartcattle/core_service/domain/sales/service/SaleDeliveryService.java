package com.smartcattle.core_service.domain.sales.service;

import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.available;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.valid;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Readings;
import com.smartcattle.core_service.domain.operations.acceptance.SaleRun;
import com.smartcattle.core_service.domain.sales.dto.SaleDeliveryDtos.Clearance;
import com.smartcattle.core_service.domain.sales.dto.SaleDeliveryDtos.Cow;
import com.smartcattle.core_service.domain.sales.dto.SaleDeliveryDtos.DeliverRequest;
import com.smartcattle.core_service.domain.sales.dto.SaleDeliveryDtos.Delivery;
import com.smartcattle.core_service.domain.sales.dto.SalePlanDtos.Item;
import com.smartcattle.core_service.domain.sales.policy.SaleWithdrawalPolicy;
import com.smartcattle.core_service.domain.sales.repository.SalePlanRepository;
import com.smartcattle.core_service.domain.sales.repository.SaleWeighRepository;
import com.smartcattle.core_service.domain.sales.service.SaleTransactionService.DeliveryLine;
import jakarta.validation.Validator;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Bán bò · giao bò: the owner reviews a ticket's Cân & giao bò (each cow with its full readings, its clearance at the time
 * it boarded and its tạm tính) and confirms the delivery in one step, in this order: ① every boarded cow clear of
 * withdrawal at its boarding time (one blocked cow stops it all), ② their readings into each cow's record at the time
 * measured, ③ the sale at the accepted weight × the agreed price, each cow sold at its boarding time, ④ the cows not
 * delivered leave the ticket, or stay on it for a later run.
 */
@Service
@RequiredArgsConstructor
public class SaleDeliveryService {
    private static final Set<String> OPEN = Set.of("PLANNED", "PARTIALLY_SOLD");
    private final FarmCommandGuard guard;
    private final SalePlanRepository plans;
    private final SaleWeighRepository weighs;
    private final SaleRun run;
    private final SaleWithdrawalPolicy withdrawal;
    private final SaleTransactionService sales;
    private final Validator validator;

    @Transactional(readOnly = true)
    public Delivery get(UUID farm, UUID plan) {
        guard.authorize(farm, true);
        return build(farm, plan);
    }

    /** The delivery a run belongs to (Duyệt kết quả shows it with the run); 404 when the task is no ticket's run. */
    @Transactional(readOnly = true)
    public Delivery ofTask(UUID farm, UUID task) {
        guard.authorize(farm, true);
        UUID plan = weighs.planOfTask(farm, task).orElseThrow(com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException::new);
        return build(farm, plan);
    }

    /** A lot's cows for a new ticket, each with its clearance at the buyer's time (the Xuất bán sheet). */
    @Transactional(readOnly = true)
    public List<com.smartcattle.core_service.domain.sales.dto.SaleDeliveryDtos.Candidate> candidates(UUID farm, UUID lot, LocalDateTime at) {
        guard.authorize(farm, true);
        valid(lot != null && at != null, "Name the lot and the buyer's time");
        var cows = weighs.lotCows(farm, lot);
        Map<UUID, LocalDateTime> times = new LinkedHashMap<>();
        cows.forEach(c -> times.put(c.getKey(), at));
        var clear = withdrawal.clearances(farm, times);
        return cows.stream().map(c -> {
            var cl = clear.get(c.getKey());
            return new com.smartcattle.core_service.domain.sales.dto.SaleDeliveryDtos.Candidate(c.getKey(), c.getValue(),
                    new Clearance(cl.safe(), cl.reasonCode(), cl.clearAt()));
        }).toList();
    }

    @Transactional
    public Delivery deliver(UUID farm, UUID plan, String key, DeliverRequest r) {
        return guard.execute(farm, true, "POST", "/sale-plans/" + plan + "/deliveries", key, r, Delivery.class, () -> {
            valid(r != null && validator.validate(r).isEmpty(), "Invalid delivery request");
            UUID owner = guard.authorize(farm, true);
            var h = plans.get(farm, plan);
            available(OPEN.contains(h.status()), "Only an open sale ticket is delivered");
            available(h.version() == r.expectedVersion(), "Sale plan changed; reload before delivering");
            var weigh = weighs.of(farm, plan).orElse(null);
            available(weigh != null, "The ticket's weighing was not handed out");
            var done = run.of(farm, weigh.workTaskId()).orElseThrow();
            available("SUBMITTED".equals(done.reviewState()), "The weighing is not handed in");
            var items = open(plans.items(farm, plan));
            var boarded = done.cows().stream().filter(c -> "BOARDED".equals(c.outcome())).toList();
            valid(!boarded.isEmpty(), "No cow went on the truck");
            var lines = new ArrayList<DeliveryLine>();
            for (var cow : boarded) {
                Item item = items.get(cow.cattleId());
                available(item != null, "A cow on the truck left the ticket: " + cow.code());
                BigDecimal price = item.expectedPricePerKg() != null ? item.expectedPricePerKg() : h.pricePerKg();
                valid(price != null, "Set the price per kg first: " + cow.code());
                lines.add(new DeliveryLine(cow.cattleId(), null, price, item.id(), cow.boardedAt()));
            }
            // ① Withdrawal at each cow's boarding time: nothing is written while any cow is blocked.
            for (var line : lines) withdrawal.requireClearForSale(farm, List.of(line.cattleId()), line.soldAt());
            withdrawal.requireUrgentReviewsResolved(farm, lines.stream().map(DeliveryLine::cattleId).toList());
            // ② The readings enter each cow's record, as the worker's, at the time measured; the run completes.
            String note = r.note() == null || r.note().isBlank() ? null : r.note().strip();
            run.accept(farm, weigh.workTaskId(), owner, note);
            // ③ The sale at the accepted weights, each cow at the time it boarded.
            var weighed = new ArrayList<DeliveryLine>();
            for (int i = 0; i < lines.size(); i++) {
                var kg = run.readings(farm, boarded.get(i).readingsTaskId()).weightKg();
                valid(kg != null && kg.signum() > 0, "A cow on the truck has no weight: " + boarded.get(i).code());
                var l = lines.get(i);
                weighed.add(new DeliveryLine(l.cattleId(), kg, l.pricePerKg(), l.salePlanItemId(), l.soldAt()));
            }
            UUID sale = sales.deliver(farm, owner, h.buyer(), note, weighed);
            // ④ The cows not delivered leave the ticket, unless the owner keeps them for a later run.
            if (!Boolean.TRUE.equals(r.keepRest())) plans.close(farm, plan);
            plans.audit(farm, plan, owner, "DELIVER", "saleTransactionId=" + sale + ";cattle=" + weighed.size()
                    + (Boolean.TRUE.equals(r.keepRest()) ? ";keepRest" : ""));
            return build(farm, plan);
        });
    }

    /** The ticket's cows in order with what became of them on its latest run, and the tạm tính of those on the truck. */
    private Delivery build(UUID farm, UUID plan) {
        var h = plans.get(farm, plan);
        var weigh = weighs.of(farm, plan).orElse(null);
        var done = weigh == null ? null : run.of(farm, weigh.workTaskId()).orElse(null);
        Map<UUID, SaleRun.Cow> onRun = new HashMap<>();
        if (done != null) done.cows().forEach(c -> onRun.put(c.cattleId(), c));
        Map<UUID, LocalDateTime> boardedAt = new LinkedHashMap<>();
        onRun.values().stream().filter(c -> c.boardedAt() != null).forEach(c -> boardedAt.put(c.cattleId(), c.boardedAt()));
        var clear = withdrawal.deliveryClearances(farm, boardedAt);
        var cows = new ArrayList<Cow>();
        int n = 0;
        BigDecimal kg = BigDecimal.ZERO, total = new BigDecimal("0.00");
        for (Item item : plans.items(farm, plan)) {
            if ("REMOVED".equals(item.preparationStatus())) continue;
            var c = onRun.get(item.cattleId());
            String outcome = "SOLD".equals(item.preparationStatus()) ? "SOLD" : c == null ? "LEFT" : c.outcome();
            // A cow delivered on this run keeps its readings (accepted with the delivery); one sold otherwise has none here.
            Readings readings = c == null || c.readingsTaskId() == null ? null : run.readings(farm, c.readingsTaskId());
            BigDecimal price = item.expectedPricePerKg() != null ? item.expectedPricePerKg() : h.pricePerKg();
            BigDecimal amount = null;
            if ("BOARDED".equals(outcome) && readings != null && readings.weightKg() != null && price != null) {
                amount = readings.weightKg().multiply(price).setScale(2, RoundingMode.HALF_UP);
                n++;
                kg = kg.add(readings.weightKg());
                total = total.add(amount);
            } else if ("SOLD".equals(outcome) && readings != null && readings.weightKg() != null && price != null)
                // Sold on this run: what its line came to (the totals stay the tạm tính of the cows still to deliver).
                amount = readings.weightKg().multiply(price).setScale(2, RoundingMode.HALF_UP);
            var cl = clear.get(item.cattleId());
            cows.add(new Cow(item.cattleId(), item.cattleCode(), item.id(), outcome, c == null ? null : c.boardedAt(),
                    c == null ? null : c.note(), c == null ? null : c.readingsTaskId(), readings, price, amount,
                    cl == null ? null : new Clearance(cl.safe(), cl.reasonCode(), cl.clearAt())));
        }
        return new Delivery(plan, h.status(), h.version(), h.buyer(), h.pricePerKg(), h.pickupAt(),
                weigh == null ? null : weigh.workTaskId(), weigh == null ? null : weigh.status(),
                done == null ? null : done.reviewState(), done == null ? null : done.handedInAt(),
                done != null && "BUYER_LATE".equals(done.lateExcuseReason()), List.copyOf(cows), n, kg, total);
    }

    /** The ticket's cows still to deliver, by cow. */
    private static Map<UUID, Item> open(List<Item> items) {
        var out = new HashMap<UUID, Item>();
        for (Item i : items) if (!"REMOVED".equals(i.preparationStatus()) && !"SOLD".equals(i.preparationStatus())) out.put(i.cattleId(), i);
        return out;
    }
}
