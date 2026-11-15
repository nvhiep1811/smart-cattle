package com.smartcattle.core_service.integration.agent;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.farm.FarmWorkerProfileTestFixture;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** HTTP-only additions: compile against the unchanged baseline, then fail on the missing GET route. */
@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AgentMessageHistoryIntegrationTest extends FarmWorkerProfileTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @Test
    void olderPagesAreReachableWithoutChangingTheRecentWindowOrLosingTimestampTies() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner, 45);
        String route = "/agent/conversations/" + conversation;
        JsonNode recent = data(read(owner, route).andExpect(status().isOk())).path("messages");
        assertThat(recent.size()).isEqualTo(20);
        assertThat(ids(recent)).containsExactlyElementsOf(expectedIds(conversation, 26, 45));

        List<String> all = new ArrayList<>();
        for (int page = 0; page < 3; page++) {
            JsonNode response = data(read(owner, route + "/messages?page=" + page).andExpect(status().isOk()));
            assertThat(response.at("/page/page").asInt()).isEqualTo(page);
            assertThat(response.at("/page/size").asInt()).isEqualTo(20);
            assertThat(response.at("/page/totalElements").asInt()).isEqualTo(45);
            assertThat(response.at("/page/totalPages").asInt()).isEqualTo(3);
            int last = 45 - page * 20;
            List<String> pageIds = ids(response.path("items"));
            assertThat(pageIds).containsExactlyElementsOf(expectedIds(conversation, Math.max(1, last - 19), last));
            all.addAll(pageIds);
        }
        assertThat(all).hasSize(45);
        assertThat(new HashSet<>(all)).hasSize(45).containsAll(expectedIds(conversation, 1, 45));
        assertThat(data(read(owner, route + "/messages?page=3").andExpect(status().isOk()))
                .path("items").size()).isZero();
    }

    @Test
    void historyAllowsTheBoundedHundredMessageWindowButRejectsInvalidPaging() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner, 100);
        String route = "/agent/conversations/" + conversation + "/messages";
        JsonNode maximum = data(read(owner, route + "?size=100").andExpect(status().isOk()));
        assertThat(maximum.path("items").size()).isEqualTo(100);
        assertThat(maximum.at("/page/totalPages").asInt()).isEqualTo(1);
        for (String query : List.of("?size=0", "?size=101", "?page=-1", "?size=bad")) {
            read(owner, route + query).andExpect(status().isBadRequest());
        }
    }

    @Test
    void anotherMemberCannotReadACreatorsHistoryEvenInsideTheSameFarm() throws Exception {
        Actor owner = owner();
        Actor colleague = worker(owner);
        UUID conversation = conversation(owner, 25);
        read(colleague, "/agent/conversations/" + conversation + "/messages")
                .andExpect(status().isNotFound());
        Actor elsewhere = owner();
        read(elsewhere, "/agent/conversations/" + conversation + "/messages")
                .andExpect(status().isNotFound());
    }

    @Test
    void anEmptyOwnedConversationIsNotConfusedWithAnUnknownConversation() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner, 0);
        JsonNode empty = data(read(owner, "/agent/conversations/" + conversation + "/messages")
                .andExpect(status().isOk()));
        assertThat(empty.path("items").size()).isZero();
        assertThat(empty.at("/page/totalElements").asInt()).isZero();
        read(owner, "/agent/conversations/" + UUID.randomUUID() + "/messages")
                .andExpect(status().isNotFound());
    }

    @Test
    void anOlderSnapshotWhoseSourceIsNoLongerVisibleCannotBypassCurrentAuthorization() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner, 45);
        UUID removedCattle = UUID.randomUUID();
        jdbc.update("""
                UPDATE agent_messages SET role='ASSISTANT',tool_name='cattle.get',reply_kind='READ',
                    tool_result=?::jsonb,source_refs=?::jsonb WHERE id=?
                """, "{\"id\":\"" + removedCattle + "\"}",
                "[{\"resourceType\":\"CATTLE\",\"resourceId\":\"" + removedCattle + "\"}]",
                messageId(conversation, 1));
        // The affected message is outside the recent window and on the third page only.
        read(owner, "/agent/conversations/" + conversation).andExpect(status().isOk());
        read(owner, "/agent/conversations/" + conversation + "/messages?page=0").andExpect(status().isOk());
        read(owner, "/agent/conversations/" + conversation + "/messages?page=2").andExpect(status().isForbidden());
    }

    @Test
    void viewerLocaleReformatsVersionedReadHistoryWhilePreservingLegacyReadsAndAdviceText() throws Exception {
        Actor owner = owner();
        UUID conversation = conversation(owner, 0);
        UUID versionedReadId = messageId(conversation, 1);
        UUID legacyReadId = messageId(conversation, 2);
        UUID adviceId = messageId(conversation, 3);

        jdbc.update("""
                INSERT INTO agent_messages(id,conversation_id,farm_id,role,content,tool_name,reply_kind,
                    tool_result,source_refs,reply_locale,presentation_version,created_at)
                VALUES (?,?,?,'ASSISTANT',?,'herd.report','READ',?::jsonb,'[]'::jsonb,'en',1,?)
                """, versionedReadId, conversation, owner.farm(),
                "Retrieved herd report. Please review the bounded summary below.",
                "{\"totalActiveCattle\":5,\"byBarn\":[],\"byProductionBatch\":[],\"byBarnTruncated\":false}",
                Timestamp.from(Instant.parse("2026-11-01T00:00:01Z")));
        jdbc.update("""
                INSERT INTO agent_messages(id,conversation_id,farm_id,role,content,tool_name,reply_kind,
                    tool_result,source_refs,created_at)
                VALUES (?,?,?,'ASSISTANT','Legacy herd snapshot','herd.report','READ',?::jsonb,'[]'::jsonb,?)
                """, legacyReadId, conversation, owner.farm(),
                "{\"totalActiveCattle\":5,\"byBarn\":[],\"byProductionBatch\":[],\"byBarnTruncated\":false}",
                Timestamp.from(Instant.parse("2026-11-01T00:00:02Z")));
        jdbc.update("""
                INSERT INTO agent_messages(id,conversation_id,farm_id,role,content,reply_kind,reply_locale,created_at)
                VALUES (?,?,?,'ASSISTANT','Lời khuyên gốc','ADVICE','vi',?)
                """, adviceId, conversation, owner.farm(),
                Timestamp.from(Instant.parse("2026-11-01T00:00:03Z")));

        JsonNode viConversation = data(read(owner, "/agent/conversations/" + conversation, "vi").andExpect(status().isOk()))
                .path("messages");
        assertThat(viConversation.get(0).path("content").asString())
                .isEqualTo("Đã tổng hợp báo cáo tổng hợp đàn bò. Vui lòng xem các chỉ số trong phạm vi giới hạn.");
        assertThat(viConversation.get(1).path("content").asString()).isEqualTo("Legacy herd snapshot");
        assertThat(viConversation.get(2).path("content").asString()).isEqualTo("Lời khuyên gốc");

        JsonNode enPaged = data(read(owner, "/agent/conversations/" + conversation + "/messages?page=0", "en")
                .andExpect(status().isOk())).path("items");
        assertThat(enPaged.get(0).path("content").asString())
                .isEqualTo("Retrieved herd report. Please review the bounded summary below.");
        assertThat(enPaged.get(1).path("content").asString()).isEqualTo("Legacy herd snapshot");
        assertThat(enPaged.get(2).path("content").asString()).isEqualTo("Lời khuyên gốc");
    }

    private UUID conversation(Actor actor, int count) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO agent_conversations(id,farm_id,created_by) VALUES (?,?,?)", id, actor.farm(), actor.user());
        // One timestamp deliberately exercises the (created_at,id) tie breaker, not insertion order.
        for (int number = count; number >= 1; number--) {
            jdbc.update("""
                    INSERT INTO agent_messages(id,conversation_id,farm_id,role,content,created_at)
                    VALUES (?,?,?,'USER',?,?)
                    """, messageId(id, number), id, actor.farm(), "Saved question " + number,
                    Timestamp.from(Instant.parse("2026-11-01T00:00:00Z")));
        }
        return id;
    }

    private UUID messageId(UUID conversation, int number) { return new UUID(conversation.getMostSignificantBits(), number); }

    private List<String> expectedIds(UUID conversation, int first, int last) {
        List<String> result = new ArrayList<>();
        for (int number = first; number <= last; number++) result.add(messageId(conversation, number).toString());
        return result;
    }

    private List<String> ids(JsonNode messages) {
        List<String> result = new ArrayList<>();
        for (JsonNode message : messages) result.add(message.path("id").asString());
        return result;
    }

    private ResultActions read(Actor actor, String route) throws Exception {
        return read(actor, route, null);
    }

    private ResultActions read(Actor actor, String route, String acceptLanguage) throws Exception {
        var request = get(route).with(servlet -> { servlet.setRemoteAddr(actor.user().toString()); return servlet; })
                .header("Authorization", actor.bearer()).header("X-Farm-Id", actor.farm());
        if (acceptLanguage != null) {
            request.header("Accept-Language", acceptLanguage);
        }
        return mvc.perform(request);
    }

    private JsonNode data(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString()).path("data");
    }
}
