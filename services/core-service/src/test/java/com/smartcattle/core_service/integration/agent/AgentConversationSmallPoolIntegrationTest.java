package com.smartcattle.core_service.integration.agent;

import com.smartcattle.core_service.testsupport.ai.AiUsageTestDatabase;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.agent.dialogue.AgentConversationNotFoundException;
import com.smartcattle.core_service.domain.agent.dialogue.AgentConversationRepository;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A real single-connection pool exposes nested queries without relying on thread scheduling. */
class AgentConversationSmallPoolIntegrationTest extends AiUsageTestDatabase {
    private HikariDataSource pool;
    private AgentConversationRepository conversations;

    @BeforeEach
    void singleConnectionRepository() {
        String schema = jdbc.queryForObject("SELECT current_schema()", String.class);
        assertThat(schema).matches("ai_usage_test_[a-f0-9]{32}");
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(System.getenv("SPRING_DATASOURCE_URL") + "?currentSchema=" + schema);
        config.setUsername(System.getenv("SPRING_DATASOURCE_USERNAME"));
        config.setPassword(System.getenv("SPRING_DATASOURCE_PASSWORD"));
        config.setMaximumPoolSize(1);
        config.setMinimumIdle(0);
        config.setConnectionTimeout(500);
        pool = new HikariDataSource(config);
        conversations = new AgentConversationRepository(new JdbcTemplate(pool),
                new ObjectMapper().findAndRegisterModules());
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
    }

    @AfterEach
    void closeOwnedPool() {
        if (pool != null) pool.close();
    }

    @Test
    void readsLatestTwentyMessagesChronologicallyWithoutAcquiringAnotherConnection() {
        Instant first = Instant.parse("2026-10-02T00:00:00Z");
        for (int i = 0; i < 22; i++) {
            jdbc.update("""
                    INSERT INTO agent_messages(id,conversation_id,farm_id,role,content,created_at)
                    VALUES (?,?,?,'USER',?,?)
                    """, UUID.randomUUID(), conversation, farm, "message-" + i,
                    Timestamp.from(first.plusSeconds(i)));
        }

        var result = conversations.get(farm, owner, conversation);

        assertThat(result.id()).isEqualTo(conversation);
        assertThat(result.farmId()).isEqualTo(farm);
        assertThat(result.createdAt()).isNotNull();
        assertThat(result.updatedAt()).isNotNull();
        assertThat(result.messages()).extracting(message -> message.content())
                .containsExactlyElementsOf(IntStream.range(2, 22).mapToObj(i -> "message-" + i).toList());
        assertThat(result.messages()).extracting(message -> message.createdAt())
                .containsExactlyElementsOf(IntStream.range(2, 22).mapToObj(first::plusSeconds).toList());
    }

    @Test
    void createsAndReadsAnEmptyConversationWithOneConnection() {
        var result = conversations.create(farm, owner);

        assertThat(result.farmId()).isEqualTo(farm);
        assertThat(result.messages()).isEmpty();
        assertThat(conversations.get(farm, owner, result.id())).isEqualTo(result);
    }

    @Test
    void rejectsAnotherFarmAnotherActorAndMissingConversation() {
        assertThatThrownBy(() -> conversations.get(UUID.randomUUID(), owner, conversation))
                .isInstanceOf(AgentConversationNotFoundException.class);
        assertThatThrownBy(() -> conversations.get(farm, worker, conversation))
                .isInstanceOf(AgentConversationNotFoundException.class);
        assertThatThrownBy(() -> conversations.get(farm, owner, UUID.randomUUID()))
                .isInstanceOf(AgentConversationNotFoundException.class);
    }
}
