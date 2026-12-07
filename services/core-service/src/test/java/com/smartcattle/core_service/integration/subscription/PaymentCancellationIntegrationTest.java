package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.CreateLink;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.Observation;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.PaymentLink;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.VerifiedPaymentEvent;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest.Operation;
import com.smartcattle.core_service.domain.subscription.gateway.PaymentGateway;
import com.smartcattle.core_service.domain.subscription.gateway.PaymentGatewayRegistry;
import com.smartcattle.core_service.domain.subscription.service.PaymentDispatchService;
import com.smartcattle.core_service.domain.subscription.service.PaymentReconciliationCoordinator;
import com.smartcattle.core_service.domain.subscription.service.SubscriptionOrderService;
import com.smartcattle.core_service.integration.payment.PayOsPaymentEvidence;
import com.smartcattle.core_service.testsupport.subscription.EntitlementTestFixtures;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BiFunction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * An owner who pressed pay by mistake can cancel the order instead of waiting for it to expire. A never-dispatched
 * order ends locally; a dispatched one is cancelled at the provider and only counts as ended once a verified provider
 * lookup says nothing was paid. A paid order is never cancelled.
 */
@SpringBootTest
class PaymentCancellationIntegrationTest {
    private static final URI CANCEL = URI.create("https://app.example/cancel");
    private static final URI RETURN = URI.create("https://app.example/return");
    private static final String CHANNEL = "cancel-test-channel";
    private static final long PRICE = 10000;

    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired SubscriptionOrderService orders;
    @Autowired PaymentDispatchService ledger;
    private UUID farm;
    private UUID plan;
    private UUID order;
    private User owner;
    private User stranger;
    private ServletRequestAttributes requestAttributes;
    private final List<Long> cancelled = new ArrayList<>();

    @BeforeEach void setup() {
        farm = UUID.randomUUID(); plan = UUID.randomUUID();
        owner = user("cancel_owner_");
        stranger = user("cancel_stranger_");
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Cancel test')", farm);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')",
                UUID.randomUUID(), farm, owner.getId());
        jdbc.update("INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status) VALUES (?,?,'Paid',?,'VND',1,'ACTIVE')",
                plan, "CANCEL_" + plan, PRICE);
        EntitlementTestFixtures.configure(jdbc, plan);
        authenticate(owner);
        order = prepare();
    }

    @AfterEach void cleanup() {
        SecurityContextHolder.clearContext(); RequestContextHolder.resetRequestAttributes();
        if (requestAttributes != null) requestAttributes.requestCompleted();
        jdbc.update("DELETE FROM subscription_orders WHERE farm_id=?", farm);
        jdbc.update("DELETE FROM farm_memberships WHERE farm_id=?", farm);
        jdbc.update("DELETE FROM farms WHERE id=?", farm);
        jdbc.update("DELETE FROM service_plans WHERE id=?", plan);
        users.deleteById(owner.getId());
        users.deleteById(stranger.getId());
    }

    @Test void preparedOrderEndsLocallyWithoutProviderAndFreesTheFarm() {
        var result = coordinator((code, amount) -> { throw new AssertionError("Unexpected lookup"); }).cancel(farm, order);
        assertThat(result).isNull();
        assertThat(cancelled).isEmpty();
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_orders WHERE id=?", String.class, order)).isEqualTo("EXPIRED");
        assertThat(prepare()).isNotEqualTo(order);
    }

    @Test void dispatchedOrderEndsOnlyWhenTheVerifiedLookupSaysUnpaid() {
        long code = dispatch();
        var result = coordinator((c, amount) -> new Observation(c, amount, "test-link", "CANCELLED", 0, amount, null))
                .cancel(farm, order);
        assertThat(cancelled).containsExactly(code);
        assertThat(result.observation().status()).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("SELECT checkout_resolved_at IS NOT NULL FROM subscription_orders WHERE id=?",
                Boolean.class, order)).isTrue();
        assertThat(orders.get(farm, order).checkoutResolvedAt()).isNotNull();
        assertThat(prepare()).isNotEqualTo(order);
    }

    @Test void paidOrderIsNeverEndedEvenIfTheCancelCallReturns() {
        dispatch();
        coordinator((c, amount) -> new Observation(c, amount, "test-link", "PAID", amount, 0, null)).cancel(farm, order);
        assertThat(jdbc.queryForObject("SELECT checkout_resolved_at IS NULL FROM subscription_orders WHERE id=?",
                Boolean.class, order)).isTrue();
        assertThat(orders.get(farm, order).checkoutResolvedAt()).isNull();
        assertThatThrownBy(this::prepare).isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode()).isEqualTo(ErrorCode.SUBSCRIPTION_ORDER_ALREADY_OPEN);
    }

    @Test void failedProviderCancelStillDecidesByLookupAndKeepsPendingOpen() {
        dispatch();
        var registry = registry((c, amount) -> new Observation(c, amount, "test-link", "PENDING", 0, amount, null), true);
        new PaymentReconciliationCoordinator(ledger, registry).cancel(farm, order);
        assertThat(jdbc.queryForObject("SELECT checkout_resolved_at IS NULL FROM subscription_orders WHERE id=?",
                Boolean.class, order)).isTrue();
    }

    @Test void orderStillCreatingItsLinkCannotBeCancelled() {
        ledger.begin(farm, order, CHANNEL, CANCEL, RETURN);
        assertThatThrownBy(() -> coordinator((c, amount) -> { throw new AssertionError("Unexpected lookup"); }).cancel(farm, order))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode()).isEqualTo(ErrorCode.CONFLICT);
        assertThat(cancelled).isEmpty();
    }

    @Test void anotherUsersFarmOrderCannotBeCancelled() {
        authenticate(stranger);
        assertThatThrownBy(() -> coordinator((c, amount) -> { throw new AssertionError("Unexpected lookup"); }).cancel(farm, order))
                .isInstanceOf(AppException.class);
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_orders WHERE id=?", String.class, order)).isEqualTo("PREPARED");
    }

    private long dispatch() {
        var ticket = ledger.begin(farm, order, CHANNEL, CANCEL, RETURN);
        CreateLink request = ticket.request();
        ledger.complete(ticket, new PaymentLink(request.orderCode(), request.amount(), "test-link",
                URI.create("https://pay.payos.vn/web/test-link"), "qr-test"));
        return request.orderCode();
    }

    private UUID prepare() {
        return orders.prepare(farm, UUID.randomUUID().toString(),
                new PrepareSubscriptionOrderRequest(plan, 0L, Operation.PURCHASE)).id();
    }

    private PaymentReconciliationCoordinator coordinator(BiFunction<Long, Long, Observation> lookup) {
        return new PaymentReconciliationCoordinator(ledger, registry(lookup, false));
    }

    private PaymentGatewayRegistry registry(BiFunction<Long, Long, Observation> lookup, boolean cancelFails) {
        PaymentGateway gateway = new PaymentGateway() {
            @Override public String channel() { return CHANNEL; }
            @Override public PaymentLink create(CreateLink request) { throw new AssertionError("Unexpected create"); }
            @Override public Observation lookup(long code, long amount) { return lookup.apply(code, amount); }
            @Override public void cancel(long code, long amount) {
                cancelled.add(code);
                if (cancelFails) throw new IllegalStateException("provider unavailable");
            }
            @Override public VerifiedPaymentEvent recoveredEvidence(Observation observation) {
                return PayOsPaymentEvidence.recovered(observation);
            }
        };
        return new PaymentGatewayRegistry(List.of(gateway), CHANNEL);
    }

    private User user(String prefix) {
        String name = prefix + UUID.randomUUID();
        return users.saveAndFlush(User.builder().username(name).email(name + "@example.test").password("unused").build());
    }

    private void authenticate(User user) {
        if (requestAttributes != null) requestAttributes.requestCompleted();
        requestAttributes = new ServletRequestAttributes(new MockHttpServletRequest());
        RequestContextHolder.setRequestAttributes(requestAttributes);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
    }
}
