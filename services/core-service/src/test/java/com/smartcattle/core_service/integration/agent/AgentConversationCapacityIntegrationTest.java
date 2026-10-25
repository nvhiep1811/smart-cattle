package com.smartcattle.core_service.integration.agent;

import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.agent.api.AgentIntent;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.proposal.DelegatedProposalTestDatabase;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest(properties = {"app.subscription.entitlements.mode=ENFORCE",
        "APP_AGENT_ACTIONS_ENABLED=true", "app.mcp.enabled=false",
        "app.proposals.delegated.creation-enabled=true"})
class AgentConversationCapacityIntegrationTest extends DelegatedProposalTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();

    @DynamicPropertySource
    static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }

    @AfterAll
    static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    private final AtomicInteger providerCalls = new AtomicInteger();

    @BeforeEach
    void countProviderDispatches() {
        providerCalls.set(0);
        when(planner.plan(anyString(), anyList())).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            providerCalls.incrementAndGet();
            return unsupportedMessage();
        });
        when(drafts.plan(anyString())).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            providerCalls.incrementAndGet();
            return unsupportedDraft();
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"messages", "action-drafts", "delegated-action-drafts"})
    void fullConversationRejectsFreshRequestWithoutCallingProviderOrSpendingQuota(String route) throws Exception {
        selectRequester(route);
        fill(100);

        submit(route, key(), "Yêu cầu mới", 409);

        assertThat(providerCalls).hasValue(0);
        assertThat(messages()).isEqualTo(100);
        assertThat(counter("used")).isZero();
        assertThat(counter("reserved")).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"messages", "action-drafts", "delegated-action-drafts"})
    void oldSuccessfulReplayStillWorksAt100MessagesWithoutAnotherProviderCall(String route) throws Exception {
        selectRequester(route);
        String requestKey = key();
        JsonNode saved = submit(route, requestKey, "Yêu cầu đã hoàn thành", 201).path("data");
        // Push the saved exchange outside the repository's bounded recent-history window.
        fill(98);

        JsonNode replay = submit(route, requestKey, "Yêu cầu đã hoàn thành", 201).path("data");

        assertThat(replay).isEqualTo(saved);
        assertThat(providerCalls).hasValue(1);
        assertThat(messages()).isEqualTo(100);
        assertThat(counter("used")).isEqualTo(1);
        assertThat(counter("reserved")).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"messages", "action-drafts", "delegated-action-drafts"})
    void finalAtomicGuardAllowsOnlyOneOfTwoConcurrentExchangesAt98Messages(String route) throws Exception {
        selectRequester(route);
        fill(98);
        CountDownLatch entered = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(invocation -> {
            awaitProvider(entered, release);
            return unsupportedMessage();
        }).when(planner).plan(anyString(), anyList());
        doAnswer(invocation -> {
            awaitProvider(entered, release);
            return unsupportedDraft();
        }).when(drafts).plan(anyString());

        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> responseStatus(route, key(), "Yêu cầu thứ nhất"));
            var second = executor.submit(() -> responseStatus(route, key(), "Yêu cầu thứ hai"));
            try {
                assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
            } finally {
                release.countDown();
            }
            assertThat(List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(201, 409);
        } finally {
            release.countDown();
        }

        assertThat(providerCalls).hasValue(2);
        assertThat(messages()).isEqualTo(100);
        assertThat(counter("used")).isEqualTo(1);
        assertThat(counter("reserved")).isZero();
    }

    private void selectRequester(String route) throws Exception {
        if ("delegated-action-drafts".equals(route)) {
            Worker requester = worker();
            actor = requester.actor();
            conversation = requester.conversation();
        }
    }

    private void awaitProvider(CountDownLatch entered, CountDownLatch release) throws InterruptedException {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
        providerCalls.incrementAndGet();
        entered.countDown();
        if (!release.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Planner barrier timed out");
    }

    private int responseStatus(String route, String requestKey, String content) throws Exception {
        return mvc.perform(as(post("/agent/conversations/{id}/" + route, conversation), actor)
                        .header("Idempotency-Key", requestKey).contentType("application/json")
                        .content(json.writeValueAsString(Map.of("content", content))))
                .andReturn().getResponse().getStatus();
    }

    private void fill(int count) {
        for (int i = 0; i < count; i++) {
            jdbc.update("INSERT INTO agent_messages(id,conversation_id,farm_id,role,content) "
                    + "VALUES (?,?,?,'USER','existing')", UUID.randomUUID(), conversation, actor.farm());
        }
    }

    private static AgentIntent unsupportedMessage() {
        return new AgentIntent(ReplyKind.UNSUPPORTED, "none", null, null, null, null, null, null);
    }

    private static AgentActionDraftChoice unsupportedDraft() {
        return new AgentActionDraftChoice.NoAction(AgentActionDraftChoice.Reason.UNSUPPORTED, null);
    }
}
