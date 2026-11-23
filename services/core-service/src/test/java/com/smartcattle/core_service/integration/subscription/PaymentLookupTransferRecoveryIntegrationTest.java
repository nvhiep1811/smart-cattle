package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.domain.auth.api.AuthenticationOrigin;
import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.platform.payment.PaymentRecoveryOperatorService;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.PaymentLink;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.VerifiedPaymentEvent;
import com.smartcattle.core_service.domain.subscription.dto.PaymentRecoveryDtos.Kind;
import com.smartcattle.core_service.domain.subscription.dto.PaymentRecoveryDtos.Candidate;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest.Operation;
import com.smartcattle.core_service.domain.subscription.gateway.PaymentGatewayRegistry;
import com.smartcattle.core_service.domain.subscription.resolution.PaymentEventResolutionDtos.Action;
import com.smartcattle.core_service.domain.subscription.resolution.PaymentEventResolutionDtos.Command;
import com.smartcattle.core_service.domain.subscription.resolution.PaymentEventResolutionService;
import com.smartcattle.core_service.domain.subscription.service.PaymentDispatchService;
import com.smartcattle.core_service.domain.subscription.service.PaymentRecoveryCoordinator;
import com.smartcattle.core_service.domain.subscription.service.PaymentRecoveryService;
import com.smartcattle.core_service.domain.subscription.service.PaymentSettlementService;
import com.smartcattle.core_service.domain.subscription.service.SubscriptionOrderService;
import com.smartcattle.core_service.domain.subscription.upgrade.UpgradeCheckoutService;
import com.smartcattle.core_service.domain.subscription.upgrade.UpgradeQuoteService;
import com.smartcattle.core_service.domain.subscription.upgrade.UpgradeQuoteRequest;
import com.smartcattle.core_service.integration.payment.HttpPayOsClient;
import com.smartcattle.core_service.integration.payment.PayOsPaymentGateway;
import com.smartcattle.core_service.integration.payment.PayOsSettings;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.subscription.EntitlementTestFixtures;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** Authentic GET parser/signature/adapter plus real journals; only the loopback merchant response is synthetic. */
@SpringBootTest(properties={"app.payos.reconciliation.min-interval=0s",
        "app.subscription.upgrades.enabled=true", "app.payments.recovery.dispatch-grace=1s"})
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
class PaymentLookupTransferRecoveryIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA=new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void drop(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired SubscriptionOrderService orders;
    @Autowired PaymentDispatchService dispatch;
    @Autowired PaymentSettlementService settlements;
    @Autowired PaymentRecoveryService recovery;
    @Autowired PaymentRecoveryOperatorService operators;
    @Autowired PaymentEventResolutionService resolutions;
    @Autowired UpgradeQuoteService quotes;
    @Autowired UpgradeCheckoutService checkout;
    private UUID farm,order;
    private long code;
    private User admin,owner;
    private long lookupAmount=10000;
    private String lookupLink="split-link";
    private HttpServer server;
    private HttpPayOsClient client;
    private PaymentRecoveryCoordinator coordinator;
    private String response;
    private ServletRequestAttributes attributes;

    @BeforeEach void fixture() throws Exception {
        owner=users.saveAndFlush(User.builder().username("lookup_owner_"+UUID.randomUUID()).password("fixture-only").build());
        admin=users.saveAndFlush(User.builder().username("lookup_admin_"+UUID.randomUUID()).password("fixture-only")
                .platformRole(PlatformRole.SUPER_ADMIN).authenticationGeneration(1).build());
        farm=UUID.randomUUID(); UUID plan=UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Verified lookup transfer fixture')",farm);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')",UUID.randomUUID(),farm,owner.getId());
        jdbc.update("INSERT INTO farm_subscriptions(id,farm_id,service_plan_id,status,started_at) "
                +"SELECT ?,?,id,'ACTIVE',now() FROM service_plans WHERE is_default=true",UUID.randomUUID(),farm);
        jdbc.update("INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status) "
                +"VALUES (?,?,'Lookup recovery fixture',10000,'VND',1,'ACTIVE')",plan,"LOOKUP_"+plan);
        EntitlementTestFixtures.configure(jdbc,plan);
        attributes=new ServletRequestAttributes(new MockHttpServletRequest()); RequestContextHolder.setRequestAttributes(attributes);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(owner,null,List.of()));
        order=orders.prepare(farm,UUID.randomUUID().toString(),new PrepareSubscriptionOrderRequest(plan,0L,Operation.PURCHASE)).id();
        var ticket=dispatch.begin(farm,order,"lookup-merchant",URI.create("https://example.test/cancel"),URI.create("https://example.test/return"));
        code=ticket.request().orderCode();
        dispatch.complete(ticket,new PaymentLink(code,10000,"split-link",URI.create("https://example.test/pay"),"fixture-qr"));
        jdbc.update("UPDATE subscription_orders SET dispatched_at=now()-interval '10 minutes' WHERE id=?",order);
        SecurityContextHolder.clearContext(); RequestContextHolder.resetRequestAttributes();
        response=signed(split());
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/",exchange->{
            byte[] bytes=response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type","application/json"); exchange.sendResponseHeaders(200,bytes.length);
            try(var body=exchange.getResponseBody()) { body.write(bytes); } finally { exchange.close(); }
        });
        server.start();
        client=new HttpPayOsClient(new PayOsSettings(true,URI.create("http://127.0.0.1:"+server.getAddress().getPort()),
                "fixture-client","fixture-api","fixture-checksum",Duration.ofSeconds(2)));
        var gateway=new PayOsPaymentGateway("lookup-merchant",request->{throw new AssertionError("Recovery must not create a payment");},client);
        coordinator=new PaymentRecoveryCoordinator(recovery,new PaymentGatewayRegistry(List.of(gateway),"lookup-merchant"),new SimpleMeterRegistry());
    }

    @AfterEach void close() {
        SecurityContextHolder.clearContext(); RequestContextHolder.resetRequestAttributes();
        if(client!=null) client.close(); if(server!=null) server.stop(0); if(attributes!=null) attributes.requestCompleted();
    }

    @Test void signedSplitLookupWithoutAnyWebhookCreatesTwoRealFactsAndCanBeRefundedIndividually() {
        coordinator.scanReconciliations();
        assertSplitFacts();
        authenticateOperator();
        var cases=resolutions.queue(100,0).stream().filter(item->item.orderId().equals(order)).toList();
        assertThat(cases).hasSize(2);
        for(var item:cases) {
            resolutions.decide(farm,order,item.eventId(),"approve-"+item.eventId(),command(Action.APPROVE_REFUND,0,"review-"+item.eventId()));
            var receipt=resolutions.decide(farm,order,item.eventId(),"record-"+item.eventId(),command(Action.RECORD_REFUND,1,"outbound-"+item.eventId()));
            assertThat(receipt.amountVnd()).isEqualTo(item.amountVnd());
        }
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_orders WHERE id=?",String.class,order)).isEqualTo("PAYMENT_RESOLVED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_payment_refund_evidence WHERE payment_event_id IN "
                +"(SELECT id FROM subscription_payment_events WHERE subscription_order_id=?)",Integer.class,order)).isEqualTo(2);
        assertNoAllocation();
    }

    @Test void priorFourThousandWebhookIsNotReboundToTheTenThousandAggregate() {
        var original=settlements.accept("lookup-merchant",new VerifiedPaymentEvent(code,4000,"VND","split-link",reference("A"),
                "00",true,"2026-11-14T00:00:00Z","a".repeat(64)));
        coordinator.scanReconciliations();
        assertSplitFacts();
        assertThat(jdbc.queryForObject("SELECT id FROM subscription_payment_events WHERE subscription_order_id=? AND provider_reference=?",
                UUID.class,order,reference("A"))).isEqualTo(original.eventId());
        assertThat(jdbc.queryForObject("SELECT event_hash FROM subscription_payment_events WHERE id=?",String.class,original.eventId())).isEqualTo("a".repeat(64));
    }

    @Test void operatorRetryOfTheSameSignedLookupDoesNotDuplicateFactsOrGrantEntitlement() {
        coordinator.scanReconciliations(); assertSplitFacts();
        authenticateOperator();
        long version=jdbc.queryForObject("SELECT version FROM subscription_payment_recovery WHERE subscription_order_id=? AND kind='RECONCILIATION'",Long.class,order);
        operators.requeue(Kind.RECONCILIATION,order,version,"Recheck trusted individual transfer observations");
        SecurityContextHolder.clearContext();
        coordinator.scanReconciliations(); coordinator.scanSettlements();
        assertSplitFacts(); assertNoAllocation();
    }

    @Test void invalidSignedLookupCannotCreateAnyTransferOrSettlement() {
        response=response.replace(reference("A"),reference("A")+"-tampered");
        coordinator.scanReconciliations();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_payment_events WHERE subscription_order_id=?",Integer.class,order)).isZero();
        assertNoAllocation();
    }

    @Test void oneExactSignedTransferStillUsesTheExistingAutomaticSettlementFlow() throws Exception {
        response=signed("[{\"amount\":10000,\"reference\":\""+reference("full")+"\",\"transactionDateTime\":\"2026-11-14T00:00:00Z\"}]");
        coordinator.scanReconciliations(); coordinator.scanSettlements();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_payment_events WHERE subscription_order_id=?",Integer.class,order)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_payment_settlements WHERE subscription_order_id=?",String.class,order)).isEqualTo("APPLIED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_entitlement_terms WHERE source_order_id=?",Integer.class,order)).isEqualTo(1);
    }

    @Test void timelySingleTransferUpgradeWithoutWebhookRetainsSignedTimeAndApplies() throws Exception {
        String paidAt=prepareUpgradeLookup(null);
        coordinator.scanReconciliations(); coordinator.scanSettlements();
        assertThat(jdbc.queryForObject("SELECT transaction_date_time FROM subscription_payment_events WHERE subscription_order_id=?",
                String.class,order)).isEqualTo(paidAt);
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_payment_settlements WHERE subscription_order_id=?",
                String.class,order)).isEqualTo("APPLIED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_entitlement_terms WHERE source_order_id=?",Integer.class,order)).isEqualTo(1);
    }

    @Test void signedLookupDoesNotTurnAnInvalidUpgradeTimeIntoProvenPaymentTiming() throws Exception {
        prepareUpgradeLookup("not-a-time");
        coordinator.scanReconciliations(); coordinator.scanSettlements();
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_payment_settlements WHERE subscription_order_id=?",
                String.class,order)).isEqualTo("REQUIRES_RECONCILIATION");
        assertThat(jdbc.queryForObject("SELECT reconciliation_reason FROM subscription_upgrade_quotes WHERE checkout_order_id=?",
                String.class,order)).isEqualTo("TIME_UNPROVEN");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_entitlement_terms WHERE source_order_id=?",Integer.class,order)).isZero();
    }

    @Test void matchingSignedLookupAddsUpgradeTimeProofWithoutRewritingAnEarlierWebhook() throws Exception {
        String paidAt=prepareUpgradeLookup(null);
        var claim=recovery.claim(new Candidate(Kind.RECONCILIATION,farm,order,null)).orElseThrow();
        String originalHash=UUID.randomUUID().toString().replace("-","").repeat(2);
        var original=settlements.accept("lookup-merchant",new VerifiedPaymentEvent(code,lookupAmount,"VND",lookupLink,
                reference("timely"),"00",true,null,originalHash));
        var gateway=new PayOsPaymentGateway("lookup-merchant",request->{throw new AssertionError("No payment creation");},client);
        var observed=gateway.lookup(code,lookupAmount);
        assertThat(recovery.observed(claim,observed,gateway.recoveredEvidence(observed),gateway.recoveredTransfers(observed))).isTrue();
        coordinator.scanSettlements();
        assertThat(jdbc.queryForObject("SELECT event_hash FROM subscription_payment_events WHERE id=?",String.class,original.eventId())).isEqualTo(originalHash);
        assertThat(jdbc.queryForObject("SELECT transaction_date_time FROM subscription_payment_events WHERE id=?",String.class,original.eventId())).isNull();
        assertThat(jdbc.queryForObject("SELECT raw_time FROM subscription_upgrade_time_evidence WHERE payment_event_id=?",String.class,original.eventId())).isEqualTo(paidAt);
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_payment_settlements WHERE payment_event_id=?",String.class,original.eventId())).isEqualTo("APPLIED");
    }

    private String prepareUpgradeLookup(String suppliedTime) throws Exception {
        var seed=settlements.accept("lookup-merchant",new VerifiedPaymentEvent(code,10000,"VND","split-link",reference("seed"),
                "00",true,Instant.now().toString(),UUID.randomUUID().toString().replace("-","").repeat(2)));
        assertThat(settlements.apply(seed.eventId()).state()).isEqualTo("APPLIED");
        UUID target=UUID.randomUUID();
        jdbc.update("INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status) "
                +"VALUES (?,?,'Lookup upgrade fixture',20000,'VND',1,'ACTIVE')",target,"LOOKUP_UP_"+target);
        EntitlementTestFixtures.configure(jdbc,target);
        jdbc.update("UPDATE service_plans SET entitlement_policy=jsonb_set(entitlement_policy,'{limits,activeCattle}','100'::jsonb) WHERE id=?",target);
        RequestContextHolder.setRequestAttributes(attributes);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(owner,null,List.of()));
        var quote=quotes.prepare(farm,UUID.randomUUID().toString(),new UpgradeQuoteRequest(target,0L));
        lookupAmount=quote.cashDueVnd();
        assertThat(lookupAmount).isPositive();
        order=checkout.prepare(farm,quote.id()).id();
        var ticket=dispatch.begin(farm,order,"lookup-merchant",URI.create("https://example.test/cancel"),URI.create("https://example.test/return"));
        code=ticket.request().orderCode(); lookupLink="upgrade-"+order;
        dispatch.complete(ticket,new PaymentLink(code,lookupAmount,lookupLink,URI.create("https://example.test/upgrade"),"fixture-qr"));
        SecurityContextHolder.clearContext(); RequestContextHolder.resetRequestAttributes();
        String time=suppliedTime==null?Instant.now().toString():suppliedTime;
        response=signed("[{\"amount\":"+lookupAmount+",\"reference\":\""+reference("timely")+"\",\"transactionDateTime\":\""+time+"\"}]");
        // Wait for the real recovery grace; do not forge a dispatch before the quote or weaken timing guards.
        await().atMost(Duration.ofSeconds(5)).until(()->recovery.candidates(Kind.RECONCILIATION).stream().anyMatch(item->item.orderId().equals(order)));
        return time;
    }

    private void assertSplitFacts() {
        assertThat(jdbc.queryForList("SELECT amount FROM subscription_payment_events WHERE subscription_order_id=? ORDER BY amount",Long.class,order))
                .containsExactly(4000L,6000L);
        assertThat(jdbc.queryForList("SELECT provider_reference FROM subscription_payment_events WHERE subscription_order_id=? ORDER BY amount",String.class,order))
                .containsExactly(reference("A"),reference("B"));
        assertThat(jdbc.queryForList("SELECT state FROM subscription_payment_events WHERE subscription_order_id=?",String.class,order)).containsOnly("REJECTED");
        assertThat(jdbc.queryForList("SELECT transaction_date_time FROM subscription_payment_events WHERE subscription_order_id=? ORDER BY amount",String.class,order))
                .containsExactly("2026-11-14T00:00:00Z","2026-11-14T00:01:00Z");
        assertThat(jdbc.queryForObject("SELECT state FROM subscription_payment_recovery WHERE subscription_order_id=? AND kind='RECONCILIATION'",String.class,order)).isEqualTo("OPERATOR_NEEDED");
        assertNoAllocation();
    }

    private void assertNoAllocation() {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_payment_settlements WHERE subscription_order_id=?",Integer.class,order)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_entitlement_terms WHERE source_order_id=?",Integer.class,order)).isZero();
    }
    private void authenticateOperator() {
        var authentication=new UsernamePasswordAuthenticationToken(admin,null,List.of(new SimpleGrantedAuthority("ROLE_SUPER_ADMIN")));
        authentication.setDetails(new AuthenticationOrigin(admin.getId(),admin.getTokenVersion(),admin.getAuthenticationGeneration()));
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }
    private Command command(Action action,long version,String evidence) { return new Command(action,version,true,true,evidence,"Verified original individual transfer"); }
    private String reference(String suffix) { return "bank-"+suffix+"-"+order; }
    private String split() {
        return "[{\"amount\":4000,\"reference\":\""+reference("A")+"\",\"transactionDateTime\":\"2026-11-14T00:00:00Z\"},"
                +"{\"amount\":6000,\"reference\":\""+reference("B")+"\",\"transactionDateTime\":\"2026-11-14T00:01:00Z\"}]";
    }
    private String signed(String transfers) throws Exception {
        String canonical="amount="+lookupAmount+"&amountPaid="+lookupAmount+"&amountRemaining=0&id="+lookupLink+"&orderCode="+code+"&status=PAID&transactions="+transfers;
        Mac mac=Mac.getInstance("HmacSHA256"); mac.init(new SecretKeySpec("fixture-checksum".getBytes(StandardCharsets.UTF_8),"HmacSHA256"));
        String signature=HexFormat.of().formatHex(mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8)));
        return "{\"code\":\"00\",\"data\":{\"amount\":"+lookupAmount+",\"amountPaid\":"+lookupAmount+",\"amountRemaining\":0,\"id\":\""+lookupLink+"\","
                +"\"orderCode\":"+code+",\"status\":\"PAID\",\"transactions\":"+transfers+"},\"signature\":\""+signature+"\"}";
    }
}
