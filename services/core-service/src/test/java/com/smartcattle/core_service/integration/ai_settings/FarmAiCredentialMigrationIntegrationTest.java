package com.smartcattle.core_service.integration.ai_settings;

import com.smartcattle.core_service.testsupport.database.HistoricalAgentMigrationFixture;

import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import static org.assertj.core.api.Assertions.*;

class FarmAiCredentialMigrationIntegrationTest extends HistoricalAgentMigrationFixture {
    @Override protected String historicalVersion() { return "107"; }

    @Test void additiveUpgradePreservesLegacyConversationsAndRejectsUnsafeCredentialRows() {
        assertThat(jdbc.queryForObject("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1", String.class)).isEqualTo("107");
        String owned = jdbc.queryForObject("SELECT current_schema()", String.class);
        assertThat(owned).matches("agent_quota_it_[a-f0-9]{32}");
        Flyway.configure().dataSource(dataSource).schemas(owned).defaultSchema(owned).locations("classpath:db/migration").load().migrate();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM agent_conversations WHERE id=? AND farm_id=? AND created_by=?", Long.class, conversation, actor.farm(), actor.user())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_ai_policies", Long.class)).isZero();
        assertThatThrownBy(() -> jdbc.update("INSERT INTO farm_ai_policies(farm_id,mode,revision,updated_by) VALUES (?,'HYBRID',1,?)", actor.farm(), actor.user()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO farm_ai_provider_keys(id,farm_id,provider,revision,status,updated_by) VALUES (?,?, 'OPENAI',1,'CONFIGURED',?)", UUID.randomUUID(), actor.farm(), actor.user()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO farm_ai_provider_keys(id,farm_id,provider,revision,status,updated_by) VALUES (?,?, 'ARBITRARY',1,'REVOKED',?)", UUID.randomUUID(), actor.farm(), actor.user()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
