package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.testsupport.database.DedicatedTestDatabase;



import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.farm.repository.FarmBillingAccessRepository;
import com.smartcattle.core_service.domain.farm.service.FarmPaidActivationService;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.repository.DefaultSubscriptionRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EnforcementMode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyState;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementPolicyCodec;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementReadinessRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementReadinessService;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementResolver;
import com.smartcattle.core_service.domain.subscription.repository.OwnerFreeAllocationRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementTermRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.LegacyEntitlementReviewRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.LegacyEntitlementReviewService;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionPolicyProperties;
import com.smartcattle.core_service.domain.subscription.repository.PaymentSettlementRepository;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionEntitlementRepository;
import com.smartcattle.core_service.domain.subscription.service.PaymentReceiptEmailPublisher;
import com.smartcattle.core_service.domain.subscription.service.PaymentSettlementService;
import com.smartcattle.core_service.domain.subscription.upgrade.UpgradeCashSettlementService;
import com.smartcattle.core_service.domain.subscription.service.SubscriptionEntitlementService;
import com.smartcattle.core_service.domain.subscription.service.SubscriptionLifecycleEmailPublisher;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/** Each fixture owns a schema on the dedicated test database, never the dev database. */
class LegacyEntitlementCoverageIntegrationTest {
    private final String schema = "entitlement_legacy_" + UUID.randomUUID().toString().replace("-", "");
    private DriverManagerDataSource root;
    private JdbcTemplate jdbc;
    private UUID farm;
    private UUID plan;
    private UUID actor;
    private Instant cutoff;

    @BeforeEach void setup() {
        String url = System.getenv("SPRING_DATASOURCE_URL");
        DedicatedTestDatabase.requireTarget(url);
        root = new DriverManagerDataSource(url, System.getenv("SPRING_DATASOURCE_USERNAME"),
                System.getenv("SPRING_DATASOURCE_PASSWORD"));
        migrate("73");
        jdbc = new JdbcTemplate(new DriverManagerDataSource(url + "?currentSchema=" + schema,
                System.getenv("SPRING_DATASOURCE_USERNAME"), System.getenv("SPRING_DATASOURCE_PASSWORD")));
        cutoff = jdbc.queryForObject("SELECT migration_cutoff FROM subscription_entitlement_rollout", Timestamp.class).toInstant();
        farm = UUID.randomUUID(); plan = UUID.randomUUID(); actor = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Legacy fixture')", farm);
        jdbc.update("INSERT INTO users(id,username,email,password) VALUES (?,?,?,'unused')",
                actor, "legacy_" + actor, actor + "@example.test");
        jdbc.update("INSERT INTO service_plans(id,code,name,price,is_default,status,billing_period_months) VALUES (?,?,'Legacy plan',120000,false,'ACTIVE',1)",
                plan, "LEGACY_" + plan);
    }

    @AfterEach void cleanup() {
        if (root != null) {
            assertThat(schema).matches("entitlement_legacy_[0-9a-f]{32}");
            new JdbcTemplate(root).execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
    }

    @Test void oldNeverDispatchedOfferExpiresWithoutChangingItsOffer() {
        UUID order = order(cutoff.minusSeconds(60), null);
        String offer = jdbc.queryForObject("SELECT offer::text FROM subscription_orders WHERE id=?", String.class, order);
        migrate(null);
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_orders WHERE id=?", String.class, order)).isEqualTo("EXPIRED");
        assertThat(jdbc.queryForObject("SELECT offer::text FROM subscription_orders WHERE id=?", String.class, order)).isEqualTo(offer);
        assertThat(jdbc.queryForObject("SELECT provider_order_code FROM subscription_orders WHERE id=?", Long.class, order)).isNull();
    }

    @Test void dispatchTimeNotCreationTimeDeterminesLegacyEligibility() {
        UUID old = order(cutoff.minusSeconds(60), cutoff.minusSeconds(30));
        // Each farm can only have one unresolved order.
        farm = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Second legacy fixture')", farm);
        UUID late = order(cutoff.minusSeconds(60), cutoff.plusSeconds(30));
        migrate(null);
        assertThat(jdbc.queryForObject("SELECT entitlement_policy_origin FROM subscription_orders WHERE id=?", String.class, old))
                .isEqualTo("LEGACY_COMPAT");
        assertThat(jdbc.queryForObject("SELECT entitlement_policy_origin FROM subscription_orders WHERE id=?", String.class, late))
                .isEqualTo("UNCONFIGURED");
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_orders WHERE id=?", String.class, late)).isEqualTo("CREATING");
    }

    @Test void foldedRenewalsArePreservedOnceAndLegacyExpiryDoesNotGainAnotherTerm() {
        Instant end = cutoff.plusSeconds(2592000);
        subscription(cutoff.minusSeconds(2592000), end, "ACTIVE");
        migrate(null); configurePolicies();
        review(); review();
        var resolver = new EntitlementResolver(jdbc, new EntitlementPolicyCodec(), new OwnerFreeAllocationRepository(jdbc));
        assertThatCode(() -> resolver.resolve(farm, cutoff)).doesNotThrowAnyException();
        assertThat(resolver.resolve(farm, cutoff).state()).isEqualTo(PolicyState.LEGACY_COMPAT);
        assertThat(resolver.resolve(farm, end).state()).isEqualTo(PolicyState.EXPLICIT);
        assertThat(resolver.resolve(farm, end).planId()).isEqualTo(UUID.fromString("00000000-0000-0000-0000-000000000001"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_entitlement_terms", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT expires_at FROM farm_entitlement_terms", Timestamp.class).toInstant()).isEqualTo(end);
        assertThat(readiness().validate().ready()).isTrue();
    }

    @Test void prepaidScheduledChangeSurvivesReviewAndBecomesEffectiveWithoutScheduler() {
        Instant boundary = cutoff.plusSeconds(2592000);
        subscription(cutoff.minusSeconds(60), boundary, "ACTIVE");
        UUID changePlan = UUID.randomUUID();
        jdbc.update("INSERT INTO service_plans(id,code,name,price,is_default,status,billing_period_months) VALUES (?,?,'Next legacy plan',90000,false,'ACTIVE',1)",
                changePlan, "NEXT_" + changePlan);
        UUID order = order(cutoff.minusSeconds(60), cutoff.minusSeconds(30));
        jdbc.update("UPDATE subscription_orders SET plan_id=?,operation='CHANGE' WHERE id=?", changePlan, order);
        jdbc.update("""
                INSERT INTO farm_subscription_changes(id,farm_id,source_order_id,service_plan_id,effective_at,expires_at,status,created_at)
                VALUES (?,?,?,?,?,?,'SCHEDULED',?)
                """, UUID.randomUUID(), farm, order, changePlan, Timestamp.from(boundary),
                Timestamp.from(boundary.plusSeconds(2592000)), Timestamp.from(cutoff.minusSeconds(20)));
        migrate(null); configurePolicies(); review();
        var resolver = new EntitlementResolver(jdbc, new EntitlementPolicyCodec(), new OwnerFreeAllocationRepository(jdbc));
        assertThatCode(() -> resolver.resolve(farm, boundary)).doesNotThrowAnyException();
        assertThat(resolver.resolve(farm, boundary).state()).isEqualTo(PolicyState.LEGACY_COMPAT);
        assertThat(resolver.resolve(farm, boundary).planId()).isEqualTo(changePlan);
        assertThat(jdbc.queryForObject("SELECT status FROM farm_subscription_changes", String.class)).isEqualTo("SCHEDULED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_entitlement_terms", Integer.class)).isEqualTo(2);
    }

    @Test void ambiguousCoverageBlocksReadinessAndDoesNotPartiallyReview() {
        subscription(cutoff.minusSeconds(60), cutoff.plusSeconds(2592000), "ACTIVE");
        subscription(cutoff.minusSeconds(30), cutoff.plusSeconds(1296000), "EXPIRED");
        migrate(null); configurePolicies();
        var result = readiness().validate();
        assertThat(result.ready()).isFalse();
        assertThat(result.blockers()).anySatisfy(issue -> assertThat(issue.farmId()).isEqualTo(farm));
        assertThatThrownBy(this::review).isInstanceOf(AppException.class);
        assertThat(jdbc.queryForObject("SELECT legacy_reviewed FROM subscription_entitlement_rollout", Boolean.class)).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_entitlement_terms", Integer.class)).isZero();
    }

    @Test void indefinitePaidCoverageIsNotUnlimitedLegacy() {
        subscription(cutoff.minusSeconds(60), null, "ACTIVE");
        migrate(null);
        assertThat(legacy().inspect().blockers()).anySatisfy(issue -> {
            assertThat(issue.farmId()).isEqualTo(farm);
            assertThat(issue.reason()).isEqualTo("INDEFINITE_PAID_COVERAGE");
        });
        assertThatThrownBy(this::review).isInstanceOf(AppException.class);
    }

    @Test void postCutoffMissingPolicyOrderBlocksActivationRatherThanBeingGrandfathered() {
        UUID order = order(cutoff.plusSeconds(10), cutoff.plusSeconds(20));
        migrate(null); configurePolicies();
        assertThat(legacy().inspect().blockers()).anySatisfy(issue -> {
            assertThat(issue.orderId()).isEqualTo(order);
            assertThat(issue.reason()).isEqualTo("UNCONFIGURED_ORDER");
        });
        assertThat(jdbc.queryForObject("SELECT entitlement_policy_origin FROM subscription_orders WHERE id=?", String.class, order))
                .isEqualTo("UNCONFIGURED");
        assertThatThrownBy(this::review).isInstanceOf(AppException.class);
    }

    @Test void readinessRequiresReviewAndExplicitDefaultAndOfferedPolicies() {
        migrate(null);
        assertThat(readiness().validate().blockers()).extracting("reason")
                .contains("LEGACY_REVIEW_REQUIRED", "UNCONFIGURED_DEFAULT_POLICY", "UNCONFIGURED_OFFERED_POLICY");
        review();
        assertThat(readiness().validate().ready()).isFalse();
        configurePolicies();
        assertThat(readiness().validate().ready()).isTrue();
    }

    @Test void reviewNeverGrandfathersNewExplicitCoverageFoldedIntoAnOldSubscription() {
        Instant boundary = cutoff.plusSeconds(1296000);
        Instant end = cutoff.plusSeconds(2592000);
        UUID subscription = subscription(cutoff.minusSeconds(60), end, "ACTIVE");
        UUID order = order(cutoff.plusSeconds(1), null);
        configureHistoricalPolicies();
        jdbc.update("UPDATE subscription_orders SET entitlement_policy_origin='EXPLICIT',entitlement_policy_snapshot=(SELECT entitlement_policy FROM service_plans WHERE id=?),entitlement_policy_revision=1 WHERE id=?", plan, order);
        jdbc.update("""
                INSERT INTO farm_entitlement_terms(id,farm_id,service_plan_id,subscription_id,source_order_id,
                    effective_at,expires_at,policy_origin,policy_snapshot,policy_revision)
                SELECT ?,?,?,?,id,?,?,'EXPLICIT',entitlement_policy_snapshot,entitlement_policy_revision
                FROM subscription_orders WHERE id=?
                """, UUID.randomUUID(), farm, plan, subscription, Timestamp.from(boundary), Timestamp.from(end), order);
        migrate(null); review();
        var resolver = new EntitlementResolver(jdbc, new EntitlementPolicyCodec(), new OwnerFreeAllocationRepository(jdbc));
        assertThat(resolver.resolve(farm, boundary.minusNanos(1000)).state()).isEqualTo(PolicyState.LEGACY_COMPAT);
        assertThat(resolver.resolve(farm, boundary).state()).isEqualTo(PolicyState.EXPLICIT);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_entitlement_terms", Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT expires_at FROM farm_entitlement_terms WHERE policy_origin='LEGACY_COMPAT'", Timestamp.class).toInstant())
                .isEqualTo(boundary);
    }

    @Test void capturedBoundaryCannotBeExtendedByRerunningReview() {
        UUID subscription = subscription(cutoff.minusSeconds(60), cutoff.plusSeconds(1296000), "ACTIVE");
        migrate(null); review();
        jdbc.update("UPDATE farm_subscriptions SET expires_at=? WHERE id=?", Timestamp.from(cutoff.plusSeconds(2592000)), subscription);
        assertThat(legacy().inspect().blockers()).extracting("reason").contains("UNCOVERED_PAID_SUBSCRIPTION");
        assertThatThrownBy(this::review).isInstanceOf(AppException.class);
        assertThat(jdbc.queryForObject("SELECT expires_at FROM farm_entitlement_terms", Timestamp.class).toInstant())
                .isEqualTo(cutoff.plusSeconds(1296000));
    }

    @Test void inventoryCannotAcceptNullBindingThroughSqlUnknown() {
        migrate(null);
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO subscription_entitlement_legacy_inventory(source_id,source_kind,farm_id,service_plan_id,effective_at)
                VALUES (?,'SUBSCRIPTION',?,?,?)
                """, UUID.randomUUID(), farm, plan, Timestamp.from(cutoff)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test void alreadyVerifiedRetryableLegacyPaymentGetsOnePurchasedInterval() {
        UUID order = order(cutoff.minusSeconds(60), cutoff.minusSeconds(30));
        PaymentSettlementService payments = payments();
        long code = jdbc.queryForObject("SELECT provider_order_code FROM subscription_orders WHERE id=?", Long.class, order);
        UUID event = tx().execute(status -> payments.accept("legacy-test", PaymentGatewayTestFixtures.recovered(code,120000,"legacy-link","legacy-reference")).eventId());
        tx().executeWithoutResult(status -> payments.markRetryable(event,"Fixture: retry before rollout"));
        migrate(null);
        tx().executeWithoutResult(status -> payments.apply(event));
        tx().executeWithoutResult(status -> payments.apply(event));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_entitlement_terms WHERE source_order_id=?", Integer.class, order)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_payment_settlements", String.class)).isEqualTo("APPLIED");
        var resolver = new EntitlementResolver(jdbc, new EntitlementPolicyCodec(), new OwnerFreeAllocationRepository(jdbc));
        assertThat(resolver.resolve(farm, Instant.now()).state()).isEqualTo(PolicyState.LEGACY_COMPAT);
        configurePolicies(); review();
        assertThat(readiness().validate().ready()).isTrue();
    }

    @Test void missingPostCutoffPolicyDoesNotBecomeLegacyWhenMoneyIsVerified() {
        UUID order = order(cutoff.plusSeconds(10), cutoff.plusSeconds(20));
        migrate(null);
        PaymentSettlementService payments = payments();
        long code = jdbc.queryForObject("SELECT provider_order_code FROM subscription_orders WHERE id=?", Long.class, order);
        UUID event = tx().execute(status -> payments.accept("legacy-test", PaymentGatewayTestFixtures.recovered(code,120000,"new-link","new-reference")).eventId());
        assertThatThrownBy(() -> tx().executeWithoutResult(status -> payments.apply(event))).isInstanceOf(AppException.class);
        tx().executeWithoutResult(status -> payments.markRetryable(event,"Policy reconciliation required"));
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_payment_settlements", String.class)).isEqualTo("RETRYABLE");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_subscriptions", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_entitlement_terms", Integer.class)).isZero();
    }

    @Test void legacyMarkerWithoutCapturedDispatchCannotGrantPurchasedRights() {
        UUID order = order(cutoff.plusSeconds(10), cutoff.plusSeconds(20));
        migrate(null);
        jdbc.update("UPDATE subscription_orders SET entitlement_policy_origin='LEGACY_COMPAT' WHERE id=?", order);
        PaymentSettlementService payments = payments();
        long code = jdbc.queryForObject("SELECT provider_order_code FROM subscription_orders WHERE id=?", Long.class, order);
        UUID event = tx().execute(status -> payments.accept("legacy-test", PaymentGatewayTestFixtures.recovered(code,120000,"fake-link","fake-reference")).eventId());
        assertThatThrownBy(() -> tx().executeWithoutResult(status -> payments.apply(event))).isInstanceOf(AppException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_entitlement_terms", Integer.class)).isZero();
    }

    @Test void defaultEnrollmentInEnforceRequiresExplicitPolicyButOffAndObserveRemainCompatible() {
        migrate(null);
        for (EnforcementMode mode : EnforcementMode.values()) {
            UUID otherFarm = UUID.randomUUID();
            jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Default policy fixture')", otherFarm);
            try (var context = new AnnotationConfigApplicationContext()) {
                context.registerBean(JdbcTemplate.class, () -> jdbc);
                context.registerBean(SubscriptionPolicyProperties.class, () -> new SubscriptionPolicyProperties(mode));
                context.registerBean(OwnerFreeAllocationRepository.class, () -> new OwnerFreeAllocationRepository(jdbc));
                context.registerBean(DefaultSubscriptionRepository.class);
                context.refresh();
                var defaults = context.getBean(DefaultSubscriptionRepository.class);
                if (mode == EnforcementMode.ENFORCE) {
                    assertThatThrownBy(() -> tx().executeWithoutResult(status -> defaults.enroll(otherFarm))).isInstanceOf(AppException.class);
                    assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_subscriptions WHERE farm_id=?", Integer.class, otherFarm)).isZero();
                    configurePolicies();
                }
                tx().executeWithoutResult(status -> defaults.enroll(otherFarm));
                assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_subscriptions WHERE farm_id=?", Integer.class, otherFarm)).isEqualTo(1);
            }
        }
    }

    @Test void renewalBeforeReviewPreservesShiftedPrepaidChangeWithoutExtendingItsDuration() {
        Instant boundary = Instant.parse("2090-11-01T00:00:00Z");
        Instant oldChangeEnd = Instant.parse("2090-12-01T00:00:00Z");
        UUID subscription = subscription(cutoff.minusSeconds(60), boundary, "ACTIVE");
        UUID next = UUID.randomUUID();
        jdbc.update("INSERT INTO service_plans(id,code,name,price,is_default,status,billing_period_months) VALUES (?,?,'Prepaid next plan',120000,false,'ACTIVE',1)", next, "SHIFT_" + next);
        UUID paidChange = order(cutoff.minusSeconds(60), cutoff.minusSeconds(30));
        jdbc.update("UPDATE subscription_orders SET plan_id=?,operation='CHANGE',status='PENDING',provider_link='{}',offer=jsonb_set(offer,'{id}',to_jsonb(?::text)) WHERE id=?", next, next.toString(), paidChange);
        PaymentSettlementService payments = payments();
        long changeCode = jdbc.queryForObject("SELECT provider_order_code FROM subscription_orders WHERE id=?", Long.class, paidChange);
        UUID changeEvent = tx().execute(status -> payments.accept("legacy-test", PaymentGatewayTestFixtures.recovered(changeCode,120000,"paid-change-link","paid-change-reference")).eventId());
        // This fixture deliberately represents V73 data, before resolution-marker
        // columns exist. Seed its historical APPLIED evidence before upgrading;
        // current application repositories must only run against the current schema.
        tx().executeWithoutResult(status -> {
            jdbc.update("UPDATE subscription_payment_settlements SET status='APPLIED',applied_at=? WHERE payment_event_id=?",
                    Timestamp.from(cutoff.minusSeconds(20)), changeEvent);
            jdbc.update("UPDATE subscription_payment_events SET state='APPLIED',processed_at=? WHERE id=?",
                    Timestamp.from(cutoff.minusSeconds(20)), changeEvent);
        });
        jdbc.update("""
                INSERT INTO farm_subscription_changes(id,farm_id,source_order_id,service_plan_id,effective_at,expires_at,status,created_at)
                VALUES (?,?,?,?,?,?,'SCHEDULED',?)
                """, UUID.randomUUID(), farm, paidChange, next, Timestamp.from(boundary), Timestamp.from(oldChangeEnd), Timestamp.from(cutoff.minusSeconds(20)));
        migrate(null); configurePolicies();
        UUID renewal = order(cutoff.plusSeconds(10), cutoff.plusSeconds(20));
        jdbc.update("""
                UPDATE subscription_orders SET operation='RENEW',basis_subscription_id=?,basis_expires_at=?,
                    entitlement_policy_origin='EXPLICIT',entitlement_policy_revision=1,
                    entitlement_policy_snapshot=(SELECT entitlement_policy FROM service_plans WHERE id=?) WHERE id=?
                """, subscription, Timestamp.from(boundary), plan, renewal);
        long renewCode = jdbc.queryForObject("SELECT provider_order_code FROM subscription_orders WHERE id=?", Long.class, renewal);
        UUID renewalEvent = tx().execute(status -> payments.accept("legacy-test", PaymentGatewayTestFixtures.recovered(renewCode,120000,"renew-link","renew-reference")).eventId());
        tx().executeWithoutResult(status -> payments.apply(renewalEvent));
        assertThatCode(this::review).doesNotThrowAnyException();
        var resolver = new EntitlementResolver(jdbc, new EntitlementPolicyCodec(), new OwnerFreeAllocationRepository(jdbc));
        assertThat(resolver.resolve(farm, oldChangeEnd.minusNanos(1000)).state()).isEqualTo(PolicyState.EXPLICIT);
        assertThat(resolver.resolve(farm, oldChangeEnd).state()).isEqualTo(PolicyState.LEGACY_COMPAT);
        assertThat(resolver.resolve(farm, oldChangeEnd).planId()).isEqualTo(next);
        assertThat(jdbc.queryForObject("SELECT expires_at FROM farm_entitlement_terms WHERE source_order_id=?", Timestamp.class, paidChange).toInstant())
                .isEqualTo(Instant.parse("2090-12-31T00:00:00Z"));
        assertThat(jdbc.queryForObject("SELECT expires_at FROM subscription_entitlement_legacy_inventory WHERE source_kind='CHANGE'", Timestamp.class).toInstant())
                .isEqualTo(oldChangeEnd);
    }

    @Test void lateVerifiedCapturedDispatchDoesNotNeedToPretendItWasPaidDuringReview() {
        UUID order = order(cutoff.minusSeconds(60), cutoff.minusSeconds(30));
        migrate(null); configurePolicies(); review();
        assertThat(legacy().inspect().dispatchedOrderCount()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_subscriptions", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_entitlement_terms", Integer.class)).isZero();
        PaymentSettlementService payments = payments();
        long code = jdbc.queryForObject("SELECT provider_order_code FROM subscription_orders WHERE id=?", Long.class, order);
        UUID event = tx().execute(status -> payments.accept("legacy-test", PaymentGatewayTestFixtures.recovered(code,120000,"late-link","late-reference")).eventId());
        tx().executeWithoutResult(status -> payments.apply(event));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_entitlement_terms", Integer.class)).isEqualTo(1);
        assertThat(readiness().validate().ready()).isTrue();
    }

    @Test void uncapturedLegacyTermIsUnavailableInsteadOfUnlimited() {
        migrate(null); configurePolicies();
        jdbc.update("""
                INSERT INTO farm_entitlement_terms(id,farm_id,service_plan_id,effective_at,expires_at,policy_origin)
                VALUES (?,?,?,?,?,'LEGACY_COMPAT')
                """, UUID.randomUUID(), farm, plan, Timestamp.from(cutoff.minusSeconds(60)), Timestamp.from(cutoff.plusSeconds(2592000)));
        var resolver = new EntitlementResolver(jdbc, new EntitlementPolicyCodec(), new OwnerFreeAllocationRepository(jdbc));
        assertThatThrownBy(() -> resolver.resolve(farm, Instant.now())).isInstanceOf(AppException.class);
        assertThat(readiness().validate().blockers()).extracting("reason").contains("UNCAPTURED_LEGACY_TERM");
    }

    @Test void uncoveredRetryablePaidChangeCannotFallBackToFreeRights() {
        migrate(null); configurePolicies();
        UUID order = order(cutoff.plusSeconds(1), null);
        jdbc.update("""
                INSERT INTO farm_subscription_changes(id,farm_id,source_order_id,service_plan_id,effective_at,expires_at,status,created_at)
                VALUES (?,?,?,?,?,?,'RETRYABLE',?)
                """, UUID.randomUUID(), farm, order, plan, Timestamp.from(cutoff.minusSeconds(60)),
                Timestamp.from(cutoff.plusSeconds(2592000)), Timestamp.from(cutoff.plusSeconds(1)));
        var resolver = new EntitlementResolver(jdbc, new EntitlementPolicyCodec(), new OwnerFreeAllocationRepository(jdbc));
        assertThatThrownBy(() -> resolver.resolve(farm, Instant.now())).isInstanceOf(AppException.class)
                .extracting(failure -> ((AppException) failure).getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE);
    }

    private PaymentSettlementService payments() {
        EntitlementPolicyCodec codec = new EntitlementPolicyCodec();
        // Provider verification/storage/subscription mutations stay real. Only email
        // delivery publishers are outside this owned-schema coverage test boundary.
        return new PaymentSettlementService(new PaymentSettlementRepository(jdbc, new ObjectMapper().findAndRegisterModules(), codec),
                new SubscriptionEntitlementService(new SubscriptionEntitlementRepository(jdbc), mock(SubscriptionLifecycleEmailPublisher.class), new EntitlementTermRepository(jdbc, codec)),
                mock(PaymentReceiptEmailPublisher.class), new FarmPaidActivationService(new FarmBillingAccessRepository(jdbc)),mock(UpgradeCashSettlementService.class));
    }
    private TransactionTemplate tx() { return new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource())); }

    private UUID subscription(Instant start, Instant end, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO farm_subscriptions(id,farm_id,service_plan_id,status,started_at,expires_at) VALUES (?,?,?,?,?,?)",
                id, farm, plan, status, Timestamp.from(start), end == null ? null : Timestamp.from(end));
        return id;
    }

    private LegacyEntitlementReviewService legacy() { return new LegacyEntitlementReviewService(new LegacyEntitlementReviewRepository(jdbc), new EntitlementPolicyCodec()); }
    private EntitlementReadinessService readiness() { return new EntitlementReadinessService(new EntitlementReadinessRepository(jdbc), legacy()); }
    private void review() {
        new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource())).executeWithoutResult(status -> legacy().review());
    }
    private void configurePolicies() {
        jdbc.update("""
                UPDATE service_plans SET entitlement_policy='{"schemaVersion":2,"capabilities":["AI_AGENT"],
                    "limits":{"activeCattle":50,"workerSeats":10,"aiAgentMonthly":31,"aiVisionMonthly":0}}',entitlement_policy_revision=1
                """);
    }

    private void configureHistoricalPolicies() {
        // This fixture represents rights written under V73, before schema 2 exists.
        jdbc.update("""
                UPDATE service_plans SET entitlement_policy='{"schemaVersion":1,"capabilities":["AI_AGENT"],
                    "limits":{"activeCattle":50,"workerSeats":10}}',entitlement_policy_revision=1
                """);
    }

    private UUID order(Instant created, Instant dispatched) {
        UUID id = UUID.randomUUID();
        long code = Math.abs(id.getLeastSignificantBits() % 1000000000L) + 1;
        String request = "{\"orderCode\":" + code + ",\"amount\":120000,\"description\":\"SMARTCATT\","
                + "\"cancelUrl\":\"https://app.example/cancel\",\"returnUrl\":\"https://app.example/return\","
                + "\"expiresAt\":\"" + cutoff.plusSeconds(3600) + "\"}";
        jdbc.update("""
                INSERT INTO subscription_orders(id,farm_id,actor_id,idempotency_key,plan_id,plan_version,
                    operation,offer,status,created_at,expires_at,provider_order_code,provider_channel,
                    dispatch_token,dispatched_at,provider_request)
                VALUES (?,?,?,?,?,0,'PURCHASE',jsonb_build_object('id',?::text,'code','LEGACY','name','Legacy plan',
                    'price',120000,'currency','VND','billingPeriodMonths',1,'defaultPlan',false,
                    'features','[]'::jsonb,'limits','{}'::jsonb,'version',0),?,?,?,?,?,?,?,?::jsonb)
                """, id, farm, actor, id.toString(), plan, plan.toString(),
                dispatched == null ? "PREPARED" : "CREATING", Timestamp.from(created),
                Timestamp.from(cutoff.plusSeconds(3600)), dispatched == null ? null : code,
                dispatched == null ? null : "legacy-test", dispatched == null ? null : UUID.randomUUID(),
                dispatched == null ? null : Timestamp.from(dispatched), dispatched == null ? null : request);
        return id;
    }

    private void migrate(String target) {
        var configuration = Flyway.configure().dataSource(root).schemas(schema).defaultSchema(schema)
                .locations("classpath:db/migration");
        if (target != null) configuration.target(target);
        configuration.load().migrate();
    }
}
