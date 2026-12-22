package com.smartcattle.core_service.integration.agent;

import com.smartcattle.core_service.domain.agent.api.AgentIntent;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.proposal.DelegatedProposalTestDatabase;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

class AgentTaskAgendaIntegrationTest extends DelegatedProposalTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static final LocalDateTime MIDNIGHT = LocalDateTime.of(2026, 12, 21, 0, 0);
    @MockitoSpyBean OperationsClock clock;
    private UUID member;

    @DynamicPropertySource
    static void ownedSchema(DynamicPropertyRegistry registry) {
        SCHEMA.bind(registry);
    }

    @AfterAll
    static void cleanup(@Autowired JdbcTemplate jdbc) {
        SCHEMA.drop(jdbc);
    }

    @BeforeEach
    void agenda() throws Exception {
        member = worker().membership();
        doReturn(MIDNIGHT.plusMinutes(1)).when(clock).now();
        when(planner.plan(anyString(), anyList())).thenReturn(new AgentIntent("work.list", null, null));
    }

    @Test
    void filtersBeforeCountingAndLimitingInStablePriorityOrder() throws Exception {
        task(-1, 1, "PLANNED", "URGENT");
        task(0, 0, "COMPLETED", "URGENT");
        task(1440, 1500, "PLANNED", "URGENT");
        String low = task(0, 5, "PLANNED", "LOW");
        String normal = task(30, 50, "PLANNED", "NORMAL");
        String urgent = task(1439, 1500, "IN_PROGRESS", "URGENT");
        String high = task(10, 20, "PLANNED", "HIGH");
        for (String day : List.of("bua nay", "bữa nay", "hôm nay", "hom nay")) {
            JsonNode answer = read(day + " con viec nao chua xong, cho toi coi 3 viec uu tien thoi");
            assertPage(answer, 4, urgent, high, normal);
            assertThat(answer.path("content").asString()).contains("3/4", "ưu tiên", "21/12");
        }
        assertPage(read("Hôm nay có tối đa 2 việc chưa xong nào?"), 4, low, high);
    }

    @Test
    void unsupportedNarrowerScopesNeverExpandToAllVisibleWork() throws Exception {
        task(0, 5, "PLANNED", "NORMAL");
        for (String prompt : List.of("Hôm nay còn việc nào ở chuồng A?", "Bữa nay còn việc nào cho Huy?",
                "Which tasks for Mary are overdue?")) {
            JsonNode answer = read(prompt);
            assertThat(answer.path("kind").asString()).isEqualTo("UNSUPPORTED");
            assertThat(answer.hasNonNull("data")).isFalse();
        }
    }

    @Test
    void clearTaskQuestionDoesNotDependOnThePlannersChoiceOfTool() throws Exception {
        when(planner.plan(anyString(), anyList())).thenReturn(new AgentIntent("herd.report", null, null));
        String task = task(0, 5, "PLANNED", "NORMAL");
        assertPage(read("Chào bạn, hôm nay còn việc nào chưa xong không?"), 1, task);
        assertPage(read("Việc bữa nay"), 1, task);
        assertPage(read("Today's tasks not completed"), 1, task);
    }

    @Test
    void overdueIsStrictAndIndependentOfTheScheduledDay() throws Exception {
        String earlier = task(-1, -1, "PLANNED", "NORMAL");
        String late = task(0, 0, "IN_PROGRESS", "NORMAL");
        task(0, 1, "PLANNED", "URGENT");
        task(0, 0, "COMPLETED", "HIGH");
        task(0, 0, "CANCELLED", "NORMAL");
        UUID barn = UUID.randomUUID();
        UUID schedule = UUID.randomUUID();
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,'Test',10,'ACTIVE')",
                barn, actor.farm());
        jdbc.update("""
                INSERT INTO care_schedules(id,farm_id,barn_id,task_content,scheduled_at,priority,
                    assigned_membership_id,status,created_by) VALUES (?,?,?,'Check',?,'NORMAL',?,'PLANNED',?)
                """, schedule, actor.farm(), barn, MIDNIGHT, member, actor.user());
        jdbc.update("""
                INSERT INTO work_tasks(id,farm_id,care_schedule_id,scheduled_at,assigned_membership_id,status,created_by)
                VALUES (?,?,?,?,?,'PLANNED',?)
                """, UUID.randomUUID(), actor.farm(), schedule, MIDNIGHT, member, actor.user());

        JsonNode overdue = read("Việc nào quá hạn? Tối đa 3 việc thôi.");
        assertPage(overdue, 2, earlier, late);
        assertThat(overdue.path("content").asString()).contains("2/2", "quá hạn").doesNotContain("hôm nay");
        assertPage(read("Viec qua han hom nay?"), 1, late);
        assertPage(read("Show me one overdue task"), 2, earlier);
    }

    private JsonNode read(String prompt) throws Exception {
        return call(as(post("/agent/conversations/{id}/messages", conversation), actor)
                .header("Idempotency-Key", key()).header("Accept-Language", "vi"),
                Map.of("content", prompt), 201).path("data");
    }

    private static void assertPage(JsonNode answer, int total, String... ids) {
        assertThat(answer.path("toolName").asString()).isEqualTo("work.list");
        assertThat(answer.at("/data/page/totalElements").asInt()).isEqualTo(total);
        assertThat(answer.at("/data/items").size()).isEqualTo(ids.length);
        for (int i = 0; i < ids.length; i++) {
            assertThat(answer.at("/data/items/" + i + "/id").asString()).isEqualTo(ids[i]);
        }
    }

    private String task(int start, int due, String status, String priority) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO work_tasks(id,farm_id,title,scheduled_at,due_at,priority,assigned_membership_id,
                    status,progress_percent,created_by) VALUES (?,?,'Inspect',?,?,?,?,?,?,?)
                """, id, actor.farm(), MIDNIGHT.plusMinutes(start), MIDNIGHT.plusMinutes(due), priority, member,
                status, status.equals("COMPLETED") ? 100 : 0, actor.user());
        return id.toString();
    }
}
