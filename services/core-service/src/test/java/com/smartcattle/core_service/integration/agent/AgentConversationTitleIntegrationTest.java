package com.smartcattle.core_service.integration.agent;

import com.smartcattle.core_service.domain.agent.api.AgentDtos.AgentTurn;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.agent.dialogue.AgentConversationRepository;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.database.DedicatedTestDatabase;
import com.smartcattle.core_service.testsupport.farm.MultiFarmTestFixture;
import java.util.List;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AgentConversationTitleIntegrationTest extends MultiFarmTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired AgentConversationRepository conversations;
    @Autowired DataSource dataSource;

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "en|Conversation", "en-US|Conversation", "vi|Cuộc trò chuyện", "vi-VN|Cuộc trò chuyện",
            "fr|Conversation", "fr-FR, en;q=0.8|Conversation",
            "fr, vi;q=0.9, en;q=0.5|Cuộc trò chuyện", "|Conversation", "*|Conversation",
            "*;q=0.8|Conversation", "en;q=0, vi;q=1|Cuộc trò chuyện",
            "vi;q=0, en;q=0.7|Conversation", "fr-FR, *;q=0.5|Conversation",
            "not_a_language|Conversation", "en;q=oops|Conversation", "''|Conversation"
    })
    void untitledTitleNegotiatesLocaleAcrossCreateDetailAndList(String language, String expected) throws Exception {
        Actor actor = actor("FARM_OWNER");
        var created = data(mvc.perform(localized(post("/agent/conversations"), actor, language))
                .andExpect(status().isCreated()));
        UUID id = UUID.fromString(created.path("id").asString());
        assertThat(created.path("title").asString()).isEqualTo(expected);
        var before = jdbc.queryForMap("SELECT title,updated_at FROM agent_conversations WHERE id=?", id);
        assertThat(before.get("title")).isNull();
        var detail = data(mvc.perform(localized(get("/agent/conversations/{id}", id), actor, language))
                .andExpect(status().isOk()));
        assertThat(detail.path("title").asString()).isEqualTo(expected);
        assertThat(detail.path("messages").isEmpty()).isTrue();
        var page = data(mvc.perform(localized(get("/agent/conversations"), actor, language))
                .andExpect(status().isOk()));
        assertThat(page.at("/items/0/title").asString()).isEqualTo(expected);
        assertThat(page.at("/items/0/id").asString()).isEqualTo(id.toString());
        assertThat(page.at("/page/totalElements").asLong()).isEqualTo(1);
        assertThat(jdbc.queryForMap("SELECT title,updated_at FROM agent_conversations WHERE id=?", id)).isEqualTo(before);
    }

    @Test void localeChangesNeverTranslateOrRewriteRealTitles() throws Exception {
        Actor actor = actor("FARM_OWNER");
        for (String title : List.of("Cuộc trò chuyện", "Conversation", "Theo dõi đàn bò", "Track cattle growth")) {
            var conversation = conversations.create(actor.farm(), actor.user());
            rename(actor, conversation.id(), title, 200);
            var before = jdbc.queryForMap("SELECT title,updated_at FROM agent_conversations WHERE id=?", conversation.id());
            for (String language : List.of("en", "vi")) {
                var detail = data(mvc.perform(localized(get("/agent/conversations/{id}", conversation.id()), actor, language))
                        .andExpect(status().isOk()));
                assertThat(detail.path("title").asString()).isEqualTo(title);
            }
            assertThat(jdbc.queryForMap("SELECT title,updated_at FROM agent_conversations WHERE id=?", conversation.id()))
                    .isEqualTo(before);
        }
        var prompted = conversations.create(actor.farm(), actor.user());
        conversations.saveDraftExchange(actor.farm(), actor.user(), prompted.id(), "Track cattle growth", "safe draft");
        assertThat(detail(actor, prompted.id()).path("title").asString()).isEqualTo("Track cattle growth");
    }

    @Test void upgradesExistingRowsWithoutChangingMessagesOrMiningPrompts() throws Exception {
        String schema="agent_title_upgrade_"+UUID.randomUUID().toString().replace("-","");
        UUID user=UUID.randomUUID(),farm=UUID.randomUUID(),conversation=UUID.randomUUID(),message=UUID.randomUUID();
        try (var connection=dataSource.getConnection()) {
            DedicatedTestDatabase.requireTarget(connection.getMetaData().getURL());
        }
        try {
            Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                    .locations("classpath:db/migration").target("117").load().migrate();
            try(var connection=dataSource.getConnection()) {
                connection.setSchema(schema);
                try(var insert=connection.prepareStatement("INSERT INTO users(id,username,email,password,enabled) VALUES (?,?,?,'unused',true)")) {
                    insert.setObject(1,user);insert.setString(2,"title_"+user);insert.setString(3,user+"@example.test");insert.executeUpdate();
                }
                try(var insert=connection.prepareStatement("INSERT INTO farms(id,name) VALUES (?,'Title migration fixture')")) {
                    insert.setObject(1,farm);insert.executeUpdate();
                }
                try(var insert=connection.prepareStatement("INSERT INTO agent_conversations(id,farm_id,created_by,updated_at) VALUES (?,?,?,'2000-01-01Z')")) {
                    insert.setObject(1,conversation);insert.setObject(2,farm);insert.setObject(3,user);insert.executeUpdate();
                }
                try(var insert=connection.prepareStatement("INSERT INTO agent_messages(id,conversation_id,farm_id,role,content) VALUES (?,?,?,'USER','legacy private prompt')")) {
                    insert.setObject(1,message);insert.setObject(2,conversation);insert.setObject(3,farm);insert.executeUpdate();
                }
            }
            Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                    .locations("classpath:db/migration").load().migrate();
            try(var connection=dataSource.getConnection()) {
                connection.setSchema(schema);
                try(var select=connection.prepareStatement("SELECT c.title,c.created_by,c.updated_at,m.id,m.content FROM agent_conversations c JOIN agent_messages m ON m.conversation_id=c.id WHERE c.id=?")) {
                    select.setObject(1,conversation);
                    try(var rows=select.executeQuery()) {
                        assertThat(rows.next()).isTrue();assertThat(rows.getString(1)).isNull();
                        assertThat(rows.getObject(2,UUID.class)).isEqualTo(user);
                        assertThat(rows.getTimestamp(3).toInstant()).isEqualTo(Instant.parse("2000-01-01T00:00:00Z"));
                        assertThat(rows.getObject(4,UUID.class)).isEqualTo(message);
                        assertThat(rows.getString(5)).isEqualTo("legacy private prompt");assertThat(rows.next()).isFalse();
                    }
                }
            }
        } finally {
            assertThat(schema).matches("agent_title_upgrade_[a-f0-9]{32}");
            try(var connection=dataSource.getConnection();var statement=connection.createStatement()) {
                statement.execute("DROP SCHEMA IF EXISTS "+schema+" CASCADE");
            }
        }
    }

    @Test void newAndLegacyConversationsHaveDisplayTitlesWithoutReadingOldMessages() throws Exception {
        Actor actor=actor("FARM_OWNER");
        var created=conversations.create(actor.farm(),actor.user());
        assertThat(detail(actor,created.id()).path("title").asString()).isEqualTo("Conversation");
        jdbc.update("INSERT INTO agent_messages(id,conversation_id,farm_id,role,content) VALUES (?,?,?,'USER','old private prompt')",
                UUID.randomUUID(),created.id(),actor.farm());
        var page=data(mvc.perform(get("/agent/conversations").header("Authorization",actor.bearer())
                .header("X-Farm-Id",actor.farm())).andExpect(status().isOk()));
        assertThat(page.at("/items/0/title").asString()).isEqualTo("Conversation");
        assertThat(page.toString()).doesNotContain("old private prompt");
        conversations.saveDraftExchange(actor.farm(),actor.user(),created.id(),"later prompt","draft");
        assertThat(detail(actor,created.id()).path("title").asString()).isEqualTo("Conversation");
        var english = data(mvc.perform(localized(get("/agent/conversations/{id}", created.id()), actor, "en"))
                .andExpect(status().isOk()));
        assertThat(english.path("title").asString()).isEqualTo("Conversation");
        assertThat(jdbc.queryForMap("SELECT title FROM agent_conversations WHERE id=?", created.id()).get("title")).isNull();
    }

    @Test void firstRegularAndDraftExchangeSeedTitleOnlyOnce() throws Exception {
        Actor actor=actor("FARM_OWNER");
        var regular=conversations.create(actor.farm(),actor.user());
        var turn=new AgentTurn(ReplyKind.UNSUPPORTED,null,"safe reply",null,List.of());
        conversations.saveExchange(actor.farm(),actor.user(),regular.id(),"  Tra cứu\n đàn   bò  ",turn);
        assertThat(detail(actor,regular.id()).path("title").asString()).isEqualTo("Tra cứu đàn bò");
        conversations.saveExchange(actor.farm(),actor.user(),regular.id(),"another question",turn);
        assertThat(detail(actor,regular.id()).path("title").asString()).isEqualTo("Tra cứu đàn bò");
        var draft=conversations.create(actor.farm(),actor.user());
        conversations.saveDraftExchange(actor.farm(),actor.user(),draft.id(),"B".repeat(130),"safe draft");
        assertThat(detail(actor,draft.id()).path("title").asString()).isEqualTo("B".repeat(120));
        var unicode=conversations.create(actor.farm(),actor.user());
        conversations.saveDraftExchange(actor.farm(),actor.user(),unicode.id(),"🐄".repeat(130),"safe draft");
        assertThat(detail(actor,unicode.id()).path("title").asString()).isEqualTo("🐄".repeat(120));
    }

    @Test void renameIsPrivateAndSurvivesLaterMessages() throws Exception {
        Actor actor=actor("FARM_OWNER"),other=actor("FIELD_WORKER");
        UUID colleagueMembership=UUID.randomUUID();
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FIELD_WORKER')",
                colleagueMembership,actor.farm(),other.user());
        var conversation=conversations.create(actor.farm(),actor.user());
        rename(new Actor(other.user(),actor.farm(),colleagueMembership,other.bearer()),conversation.id(),"not mine",404);
        assertThat(rename(actor,conversation.id(),"  Theo dõi đàn bò  ",200).path("title").asString()).isEqualTo("Theo dõi đàn bò");
        conversations.saveDraftExchange(actor.farm(),actor.user(),conversation.id(),"New prompt","draft");
        assertThat(detail(actor,conversation.id()).path("title").asString()).isEqualTo("Theo dõi đàn bò");
        for(String invalid:List.of(" ","X".repeat(121),"api_key=do-not-store")) rename(actor,conversation.id(),invalid,400);
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE id=?",actor.membership());
        rename(actor,conversation.id(),"revoked",403);
    }

    @Test void workerCanRenameOwnConversationButCannotCrossFarmAndDoesNotReceiveMessageSnapshots() throws Exception {
        Actor worker=actor("FIELD_WORKER"),otherFarm=additional(worker,"ACTIVE","ACTIVE");
        var conversation=conversations.create(worker.farm(),worker.user());
        jdbc.update("""
                INSERT INTO agent_messages(id,conversation_id,farm_id,role,content,reply_kind,tool_result)
                VALUES (?,?,?,'ASSISTANT','protected snapshot','ADVICE','{"invalid":"private-source-data"}'::jsonb)
                """,UUID.randomUUID(),conversation.id(),worker.farm());
        rename(otherFarm,conversation.id(),"wrong farm",404);
        var result=rename(worker,conversation.id(),"Ghi chú công việc",200);
        assertThat(result.path("title").asString()).isEqualTo("Ghi chú công việc");
        assertThat(result.toString()).doesNotContain("messages","protected snapshot","private-source-data");
        mvc.perform(get("/agent/conversations/{id}",conversation.id()).header("Authorization",worker.bearer())
                .header("X-Farm-Id",worker.farm())).andExpect(status().isForbidden());
        mvc.perform(patch("/agent/conversations/{id}/title",conversation.id()).header("Authorization",worker.bearer())
                .header("X-Farm-Id",worker.farm()).contentType("application/json")
                .content("{\"title\":\""+"x".repeat(8192)+"\"}")).andExpect(status().is(413));
    }

    @Test void legacySensitivePromptsAreNotCopiedIntoTitles() throws Exception {
        Actor worker=actor("FIELD_WORKER");
        for(String prompt:List.of("api_key=do-not-copy","api_\u200Bkey=do-not-copy")) {
            var conversation=conversations.create(worker.farm(),worker.user());
            conversations.saveDraftExchange(worker.farm(),worker.user(),conversation.id(),prompt,"safe draft");
            assertThat(detail(worker,conversation.id()).path("title").asString()).isEqualTo("Conversation");
            conversations.saveDraftExchange(worker.farm(),worker.user(),conversation.id(),"later harmless question","safe draft");
            assertThat(jdbc.queryForMap("SELECT title FROM agent_conversations WHERE id=?", conversation.id()).get("title")).isNull();
            var english = data(mvc.perform(localized(get("/agent/conversations/{id}", conversation.id()), worker, "en"))
                    .andExpect(status().isOk()));
            assertThat(english.path("title").asString()).isEqualTo("Conversation");
        }
    }

    private MockHttpServletRequestBuilder localized(MockHttpServletRequestBuilder request, Actor actor, String language) {
        request.header("Authorization", actor.bearer()).header("X-Farm-Id", actor.farm())
                .with(value -> { value.setRemoteAddr(actor.user().toString()); return value; });
        if (language != null) request.header("Accept-Language", language);
        return request;
    }

    private JsonNode rename(Actor actor,UUID id,String title,int expected) throws Exception {
        return data(mvc.perform(patch("/agent/conversations/{id}/title",id)
                .header("Authorization",actor.bearer()).header("X-Farm-Id",actor.farm())
                .contentType("application/json").content(json.writeValueAsString(Map.of("title",title))))
                .andExpect(status().is(expected)));
    }
    private JsonNode detail(Actor actor,UUID id) throws Exception {
        return data(mvc.perform(get("/agent/conversations/{id}",id).header("Authorization",actor.bearer())
                .header("X-Farm-Id",actor.farm())).andExpect(status().isOk()));
    }
}
