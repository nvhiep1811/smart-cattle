package com.smartcattle.core_service.domain.subscription.upgrade;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementTermRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementPolicyCodec;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionEntitlementRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** Atomic replacement projection. Original paid intervals/orders are not deleted or repriced. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class UpgradeApplicationRepository {
    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final EntitlementPolicyCodec codec;
    private final EntitlementTermRepository terms;
    private final SubscriptionEntitlementRepository subscriptions;

    record CashFunding(UUID orderId,UUID settlementId,UUID eventId,long amount,Instant paidAt,String rawTime,String zone) { }

    Optional<UpgradeApplicationDto> find(UUID farm, UUID quote) {
        return jdbc.query("SELECT response_snapshot FROM subscription_upgrade_applications WHERE farm_id=? AND quote_id=?",
                (row, n) -> json.readValue(row.getString(1), UpgradeApplicationDto.class), farm, quote).stream().findFirst();
    }

    UpgradeApplicationDto applyCredit(UpgradeQuoteRepository.FrozenQuote frozen, UUID actor,
            UpgradeApplicationPolicy.Application timing, long balance) {
        return apply(frozen,actor,timing,balance,null);
    }

    UpgradeApplicationDto applyCash(UpgradeQuoteRepository.FrozenQuote frozen,UUID actor,
            UpgradeApplicationPolicy.Application timing,long balance,CashFunding cash) {
        if (cash==null || cash.amount()!=frozen.view().cashDueVnd() || cash.amount()<=0) throw conflict();
        return apply(frozen,actor,timing,balance,cash);
    }

    private UpgradeApplicationDto apply(UpgradeQuoteRepository.FrozenQuote frozen,UUID actor,
            UpgradeApplicationPolicy.Application timing,long balance,CashFunding cash) {
        var quote = frozen.view();
        UUID farm = quote.farmId();
        var activeRows = subscriptions.lockActive(farm);
        if (activeRows.size()!=1 || activeRows.getFirst().defaultPlan()
                || !activeRows.getFirst().planId().equals(frozen.sources().getFirst().planId())) throw conflict();
        var active = activeRows.getFirst();
        UUID order = cash==null?UUID.randomUUID():cash.orderId(); UUID subscription = UUID.randomUUID();
        String policy = codec.encode(frozen.policy().policy());
        Timestamp at = Timestamp.from(timing.startsAt());
        if (cash==null) jdbc.update("""
                INSERT INTO subscription_orders(id,farm_id,actor_id,idempotency_key,plan_id,plan_version,operation,offer,
                    basis_subscription_id,basis_expires_at,status,created_at,expires_at,entitlement_policy_snapshot,
                    entitlement_policy_revision,entitlement_policy_origin,settlement_applied_at,upgrade_quote_id,payable_vnd)
                VALUES (?,?,?,?,?,?,'UPGRADE',?::jsonb,?,?,'CREDIT_APPLIED',?,?,?::jsonb,?,'EXPLICIT',?,?,0)
                """, order, farm, actor, "credit-upgrade:"+quote.id(), quote.targetPlanId(), quote.planVersion(),
                json.writeValueAsString(frozen.offer()), active.id(), active.expiresAt()==null?null:Timestamp.from(active.expiresAt()),
                at, Timestamp.from(quote.paymentDeadline()), policy, quote.policyRevision(), at, quote.id());
        else if (jdbc.update("""
                UPDATE subscription_orders SET settlement_applied_at=?
                WHERE id=? AND farm_id=? AND upgrade_quote_id=? AND payable_vnd=? AND operation='UPGRADE'
                  AND status IN ('CREATING','PENDING','RECONCILIATION_REQUIRED') AND settlement_applied_at IS NULL
                """,at,order,farm,quote.id(),cash.amount())!=1) throw conflict();
        int[][] converted = jdbc.batchUpdate("""
                UPDATE farm_entitlement_terms SET converted_at=?,converted_by_quote_id=?
                WHERE id=? AND farm_id=? AND converted_at IS NULL
                """, frozen.sources(), 100, (statement, source) -> {
                    statement.setTimestamp(1, at); statement.setObject(2,quote.id());
                    statement.setObject(3,source.termId()); statement.setObject(4,farm);
                });
        if (Arrays.stream(converted).flatMapToInt(Arrays::stream).anyMatch(count -> count!=1)) throw conflict();
        jdbc.batchUpdate("""
                UPDATE farm_subscription_changes SET status='CONVERTED',last_error=NULL
                WHERE farm_id=? AND source_order_id=? AND status IN ('SCHEDULED','RETRYABLE','APPLIED')
                """, frozen.sources(), 100, (statement, source) -> {
                    statement.setObject(1,farm); statement.setObject(2,source.sourceOrderId());
                });
        Instant oldEnd = timing.startsAt().isAfter(active.startedAt()) ? timing.startsAt() : active.startedAt().plus(1,ChronoUnit.MICROS);
        if (subscriptions.expireActive(Timestamp.from(oldEnd),active.id())!=1) throw conflict();
        subscriptions.insertActive(subscription,farm,quote.targetPlanId(),at,Timestamp.from(timing.endsAt()),
                frozen.offer().price(), frozen.offer().billingPeriodMonths());
        terms.append(farm,subscription,order,frozen.policy(),timing.startsAt(),timing.endsAt());
        UUID term = jdbc.queryForObject("SELECT id FROM farm_entitlement_terms WHERE farm_id=? AND source_order_id=?", UUID.class,farm,order);
        long cashPaid=cash==null?0:cash.amount();
        String kind=cash==null?"CREDIT":"CASH";
        long creditPaid=Math.subtractExact(quote.targetCostVnd(),cashPaid);
        var result = new UpgradeApplicationDto(quote.id(),farm,order,term,quote.targetPlanId(),"APPLIED",kind,cashPaid,
                creditPaid,timing.delayCreditVnd(),timing.recognizedServiceVnd(),balance,timing.startsAt(),timing.endsAt());
        jdbc.update("""
                INSERT INTO subscription_upgrade_applications(quote_id,farm_id,actor_id,order_id,term_id,target_plan_id,
                    funding_kind,cash_paid_vnd,credit_charged_vnd,delay_credit_vnd,recognized_service_vnd,effective_at,expires_at,
                    rounding_policy,response_snapshot,source_settlement_id,source_payment_event_id,provider_paid_at,provider_raw_time,payment_time_zone)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,'AGGREGATE_HALF_UP_V1',?::jsonb,?,?,?,?,?)
                """, quote.id(),farm,actor,order,term,quote.targetPlanId(),kind,cashPaid,creditPaid,timing.delayCreditVnd(),
                timing.recognizedServiceVnd(),at,Timestamp.from(timing.endsAt()),json.writeValueAsString(result),
                cash==null?null:cash.settlementId(),cash==null?null:cash.eventId(),cash==null?null:Timestamp.from(cash.paidAt()),
                cash==null?null:cash.rawTime(),cash==null?null:cash.zone());
        Instant pricingStart = quote.mode()==UpgradeQuoteDto.Mode.KEEP_EXPIRY ? frozen.sources().getFirst().pricingStart() : timing.startsAt();
        jdbc.update("""
                INSERT INTO subscription_monetary_segments(term_id,farm_id,source_order_id,source_upgrade_quote_id,
                    service_plan_id,recognized_vnd,currency,billing_period_months,policy_revision,policy_snapshot,
                    captured_effective_at,captured_expires_at,pricing_effective_at)
                VALUES (?,?,?,?,?,?,'VND',?,?,?::jsonb,?,?,?)
                """, term,farm,order,quote.id(),quote.targetPlanId(),timing.recognizedServiceVnd(),quote.termMonths(),
                quote.policyRevision(),policy,at,Timestamp.from(timing.endsAt()),Timestamp.from(pricingStart));
        return result;
    }

    private static AppException conflict() { return new AppException(ErrorCode.CONFLICT,"Upgrade coverage requires reconciliation"); }
}
