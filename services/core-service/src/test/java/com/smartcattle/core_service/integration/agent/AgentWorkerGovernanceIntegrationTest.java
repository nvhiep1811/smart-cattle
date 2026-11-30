package com.smartcattle.core_service.integration.agent;

import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.agent.api.AgentIntent;
import com.smartcattle.core_service.domain.agent.planning.AgentIntentPlanner;
import com.smartcattle.core_service.domain.business_tool.api.BusinessReadOperations;
import com.smartcattle.core_service.domain.business_tool.api.BusinessReadProjection;
import com.smartcattle.core_service.domain.business_tool.api.SourceRef;
import com.smartcattle.core_service.integration.ai.gateway.AiInvocationContext;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "APP_AGENT_ACTIONS_ENABLED=true",
        "app.mcp.enabled=false"})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AgentWorkerGovernanceIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void ownedSchema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanupSchema(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    private static final List<List<String>> CAPTURED_CONTEXT_HINTS = new CopyOnWriteArrayList<>();
    private static final AtomicInteger PLANNER_CALLS = new AtomicInteger();

    @TestConfiguration
    static class PlannerFixture {
        @Bean @Primary AgentIntentPlanner governancePlanner() {
            return new AgentIntentPlanner() {
                @Override
                public AgentIntent plan(String userMessage) {
                    return route(userMessage);
                }

                @Override
                public AgentIntent plan(AiInvocationContext context, String message, List<String> history,
                                        List<String> screenContextHints) {
                    PLANNER_CALLS.incrementAndGet();
                    CAPTURED_CONTEXT_HINTS.add(List.copyOf(screenContextHints));
                    return route(message);
                }

                private AgentIntent route(String prompt) {
                    if (prompt.startsWith("expense get ")) {
                        return new AgentIntent(ReplyKind.READ, "expense.get", prompt.substring(12),
                                null, null, null, null, null);
                    }
                    if (prompt.startsWith("stock get ")) {
                        return new AgentIntent(ReplyKind.READ, "stock.get", prompt.substring(10),
                                null, null, null, null, null);
                    }
                    return switch (prompt) {
                        case "expenses" -> new AgentIntent(ReplyKind.READ, "expense.list", null,
                                null, null, null, null, null);
                        case "stock" -> new AgentIntent(ReplyKind.READ, "stock.list", null,
                                null, null, null, null, null);
                        case "barns" -> new AgentIntent(ReplyKind.READ, "barn.list", null,
                                null, null, null, null, null);
                        case "weight-bl003" -> new AgentIntent(ReplyKind.READ, "cattle.growth", null,
                                null, null, null, null, null, "BL-003");
                        default -> new AgentIntent("none", null, null);
                    };
                }
            };
        }
    }

    @Autowired MockMvc mvc;
    @Autowired JsonMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired BusinessReadProjection projection;

    record Actor(UUID user, UUID farm, UUID membership, String bearer) { }

    @BeforeEach
    void resetCapture() {
        CAPTURED_CONTEXT_HINTS.clear();
        PLANNER_CALLS.set(0);
    }

    private Actor owner() throws Exception {
        String name = "gov_" + UUID.randomUUID().toString().replace("-", "");
        JsonNode data = json.readTree(mvc.perform(post("/test/farms")
                        .with(request -> { request.setRemoteAddr(name); return request; })
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("username", name,
                                "email", name + "@example.test", "password", "StrongPass!123",
                                "farmName", name))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        UUID user = UUID.fromString(data.at("/user/id").asString());
        UUID farm = UUID.fromString(data.at("/user/memberships/0/farmId").asString());
        UUID membership = jdbc.queryForObject(
                "SELECT id FROM farm_memberships WHERE farm_id=? AND user_id=?", UUID.class, farm, user);
        return new Actor(user, farm, membership, "Bearer " + data.path("token").asString());
    }

    private Actor worker(Actor owner) throws Exception {
        Actor identity = owner();
        UUID membership = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status)
                VALUES (?,?,?,'FIELD_WORKER','ACTIVE')
                """, membership, owner.farm(), identity.user());
        return new Actor(identity.user(), owner.farm(), membership, identity.bearer());
    }

    private UUID conversation(Actor actor) throws Exception {
        String body = mvc.perform(post("/agent/conversations")
                        .with(request -> { request.setRemoteAddr(actor.user().toString()); return request; })
                        .header("Authorization", actor.bearer()).header("X-Farm-Id", actor.farm()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(body).at("/data/id").asString());
    }

    private JsonNode send(Actor actor, UUID conversation, Map<String, Object> body, int expected) throws Exception {
        String response = mvc.perform(post("/agent/conversations/" + conversation + "/messages")
                        .header("Idempotency-Key", AgentRetryTestFixtures.key())
                        .with(request -> { request.setRemoteAddr(actor.user().toString()); return request; })
                        .header("Authorization", actor.bearer()).header("X-Farm-Id", actor.farm())
                        .contentType("application/json")
                        .content(json.writeValueAsString(body)))
                .andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
        return json.readTree(response);
    }

    @Test
    void workerCannotReadExpenseListOrDetailWhileOwnerCan() throws Exception {
        Actor owner = owner();
        Actor worker = worker(owner);
        UUID expense = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO expense_records(id,farm_id,category,amount,incurred_date,description,created_by,status)
                VALUES (?,?,'FEED',450000,'2026-01-10','Cam hon hop',?,'ACTIVE')
                """, expense, owner.farm(), owner.user());

        UUID workerConv = conversation(worker);
        send(worker, workerConv, Map.of("content", "expenses"), 403);
        send(worker, workerConv, Map.of("content", "expense get " + expense), 403);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id=?",
                Integer.class, workerConv)).isZero();

        JsonNode ownerList = send(owner, conversation(owner), Map.of("content", "expenses"), 201).path("data");
        assertThat(ownerList.at("/data/items/0/id").asString()).isEqualTo(expense.toString());
        assertThat(ownerList.at("/data/items/0/amount").decimalValue()).isEqualByComparingTo("450000");
    }

    @Test
    void workerStockReadsStripUnitPriceWhileOwnerReceivesUnitPrice() throws Exception {
        Actor owner = owner();
        Actor worker = worker(owner);
        UUID feedType = UUID.randomUUID();
        UUID stockItem = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO feed_types(id,farm_id,name,unit,reference_price,status)
                VALUES (?,?,'Cam tang trong','BAO',320000,'ACTIVE')
                """, feedType, owner.farm());
        jdbc.update("""
                INSERT INTO inventory_stock_items(id,farm_id,item_kind,item_id,unit,on_hand_quantity,low_stock_threshold,version,activated_by)
                VALUES (?,?,'FEED',?,'BAO',24,5,0,?)
                """, stockItem, owner.farm(), feedType, owner.user());

        UUID workerConv = conversation(worker);
        JsonNode workerList = send(worker, workerConv, Map.of("content", "stock"), 201).at("/data/data/items/0");
        assertThat(workerList.path("itemName").asString()).isEqualTo("Cam tang trong");
        assertThat(workerList.path("onHandQuantity").decimalValue()).isEqualByComparingTo("24");
        assertThat(workerList.has("unitPrice")).isFalse();

        JsonNode workerDetail = send(worker, workerConv, Map.of("content", "stock get " + stockItem), 201)
                .at("/data/data");
        assertThat(workerDetail.path("itemName").asString()).isEqualTo("Cam tang trong");
        assertThat(workerDetail.has("unitPrice")).isFalse();

        // History readback for worker must also omit unitPrice.
        JsonNode history = json.readTree(mvc.perform(get("/agent/conversations/" + workerConv)
                        .with(request -> { request.setRemoteAddr(worker.user().toString()); return request; })
                        .header("Authorization", worker.bearer()).header("X-Farm-Id", worker.farm()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).at("/data/messages");
        assertThat(history.get(1).at("/data/items/0").has("unitPrice")).isFalse();
        assertThat(history.get(3).at("/data").has("unitPrice")).isFalse();

        // Defense-in-depth projection check: even if a stock payload includes unitPrice, worker projection strips it
        // while owner projection retains it.
        Map<String, Object> rawStockWithPrice = Map.of(
                "id", stockItem.toString(),
                "itemKind", "FEED",
                "itemId", feedType.toString(),
                "itemName", "Cam tang trong",
                "unit", "BAO",
                "onHandQuantity", 24,
                "unitPrice", 320000);
        BusinessReadOperations.Result rawResult = new BusinessReadOperations.Result(
                "stock.get", "ok", rawStockWithPrice, List.of(new SourceRef("STOCK_ITEM", stockItem)));
        JsonNode projectedWorker = json.valueToTree(projection.project(rawResult, false).data());
        JsonNode projectedOwner = json.valueToTree(projection.project(rawResult, true).data());
        assertThat(projectedWorker.has("unitPrice")).isFalse();
        assertThat(projectedOwner.path("unitPrice").decimalValue()).isEqualByComparingTo("320000");
    }

    @Test
    void workerCannotCreateDirectSelfActionDraftsAndDoesNotBurnQuota() throws Exception {
        Actor owner = owner();
        Actor worker = worker(owner);
        UUID workerConv = conversation(worker);

        mvc.perform(post("/agent/conversations/" + workerConv + "/action-drafts")
                        .header("Idempotency-Key", AgentRetryTestFixtures.key())
                        .with(request -> { request.setRemoteAddr(worker.user().toString()); return request; })
                        .header("Authorization", worker.bearer()).header("X-Farm-Id", worker.farm())
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("content", "Ghi cân bò BL-001 380kg hôm nay 08:00"))))
                .andExpect(status().isForbidden());

        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_messages WHERE conversation_id=?",
                Integer.class, workerConv)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_action_proposals WHERE farm_id=?",
                Integer.class, owner.farm())).isZero();
    }

    @Test
    void screenContextEnforcesMultiTenantBolaAndInjectsVerifiedHints() throws Exception {
        Actor owner = owner();
        Actor worker = worker(owner);
        Actor secondWorker = worker(owner);
        Actor foreignOwner = owner();

        UUID barn = UUID.randomUUID();
        UUID cattle = UUID.randomUUID();
        UUID assignedTask = UUID.randomUUID();
        UUID otherWorkerTask = UUID.randomUUID();
        UUID foreignBarn = UUID.randomUUID();
        UUID foreignCattle = UUID.randomUUID();

        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,'Chuong B11',20,'ACTIVE')",
                barn, owner.farm());
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.update("""
                    INSERT INTO cattle(id,farm_id,barn_id,code,breed,sex,birth_date,status)
                    VALUES (?,?,?,'BL-003','Brahman','MALE','2025-01-01','ACTIVE')
                    """, cattle, owner.farm(), barn);
            jdbc.update("""
                    INSERT INTO cattle_intake_records(id,farm_id,cattle_id,source,entry_date,purchase_price,
                        initial_weight_kg,initial_health_status,created_by)
                    VALUES (?,?,?,'Test intake','2025-01-01',0,310,'Healthy',?)
                    """, UUID.randomUUID(), owner.farm(), cattle, owner.user());
        });
        jdbc.update("""
                INSERT INTO work_tasks(id,farm_id,title,scheduled_at,due_at,priority,assigned_membership_id,status,created_by)
                VALUES (?,?,'Cho an sang','2026-01-10 06:00','2026-01-10 07:00','NORMAL',?,'PLANNED',?)
                """, assignedTask, owner.farm(), worker.membership(), owner.user());
        jdbc.update("""
                INSERT INTO work_tasks(id,farm_id,title,scheduled_at,due_at,priority,assigned_membership_id,status,created_by)
                VALUES (?,?,'Don chuong','2026-01-10 17:00','2026-01-10 18:00','NORMAL',?,'PLANNED',?)
                """, otherWorkerTask, owner.farm(), secondWorker.membership(), owner.user());

        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,'Foreign Barn',10,'ACTIVE')",
                foreignBarn, foreignOwner.farm());
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.update("""
                    INSERT INTO cattle(id,farm_id,barn_id,code,breed,sex,birth_date,status)
                    VALUES (?,?,?,'FR-999','Angus','MALE','2025-01-01','ACTIVE')
                    """, foreignCattle, foreignOwner.farm(), foreignBarn);
            jdbc.update("""
                    INSERT INTO cattle_intake_records(id,farm_id,cattle_id,source,entry_date,purchase_price,
                        initial_weight_kg,initial_health_status,created_by)
                    VALUES (?,?,?,'Test intake','2025-01-01',0,300,'Healthy',?)
                    """, UUID.randomUUID(), foreignOwner.farm(), foreignCattle, foreignOwner.user());
        });

        UUID workerConv = conversation(worker);

        // Cross-farm cattle/barn and another worker's task must fail fast with 403 and zero planner calls.
        send(worker, workerConv, Map.of("content", "barns",
                "screenContext", Map.of("cattleId", foreignCattle.toString())), 403);
        send(worker, workerConv, Map.of("content", "barns",
                "screenContext", Map.of("barnId", foreignBarn.toString())), 403);
        send(worker, workerConv, Map.of("content", "barns",
                "screenContext", Map.of("taskId", otherWorkerTask.toString())), 403);
        assertThat(PLANNER_CALLS.get()).isZero();

        // Valid same-farm cattle + barn + own assigned task succeeds and passes server-resolved hints.
        send(worker, workerConv, Map.of("content", "barns",
                "screenContext", Map.of(
                        "cattleId", cattle.toString(),
                        "barnId", barn.toString(),
                        "taskId", assignedTask.toString())), 201);
        assertThat(PLANNER_CALLS.get()).isEqualTo(1);
        assertThat(CAPTURED_CONTEXT_HINTS.getFirst()).containsExactly(
                "cattle[code=BL-003, id=" + cattle + ", barn=Chuong B11]",
                "barn[name=Chuong B11, id=" + barn + "]",
                "work_task[title=Cho an sang, id=" + assignedTask + "]");

        // When BL-003 has no post-intake growth_records yet, cattle.growth falls back to cattle.get with initialWeightKg.
        JsonNode weightReply = send(worker, workerConv, Map.of("content", "weight-bl003",
                "screenContext", Map.of("cattleId", cattle.toString())), 201).path("data");
        assertThat(weightReply.path("toolName").asString()).isEqualTo("cattle.get");
        assertThat(weightReply.at("/data/code").asString()).isEqualTo("BL-003");
        assertThat(weightReply.at("/data/initialWeightKg").decimalValue()).isEqualByComparingTo("310");
        assertThat(weightReply.at("/data/purchasePrice").isMissingNode()).isTrue();
    }
}
