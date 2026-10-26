package com.smartcattle.core_service.domain.business_tool.proposal;

import com.smartcattle.core_service.domain.business_tool.api.BusinessActionCommand;
import com.smartcattle.core_service.domain.business_tool.proposal.ProposalRepository;

import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.CreateRequest;
import java.time.LocalDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
        "spring.flyway.default-schema=phase3a2_verify",
        "spring.jpa.properties.hibernate.default_schema=phase3a2_verify",
        "spring.datasource.hikari.schema=phase3a2_verify"})
@Transactional
class AgentActionTypedRepositoryIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired ProposalRepository proposals;

    @Test
    void newToolPayloadAndFarmTargetRoundTrip() {
        UUID actor = UUID.randomUUID();
        UUID farm = UUID.randomUUID();
        UUID conversation = UUID.randomUUID();
        jdbc.update("INSERT INTO users(id,username,email,password) VALUES (?,?,?,?)",
                actor, "agenttyped_" + actor, actor + "@example.test", "test-only");
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,?)", farm, "agent typed test");
        jdbc.update("INSERT INTO agent_conversations(id,farm_id,created_by) VALUES (?,?,?)",
                conversation, farm, actor);

        var command = new BusinessActionCommand.WorkTask(new CreateRequest(
                "Check fence", null, LocalDateTime.of(2026, 9, 29, 9, 0),
                LocalDateTime.of(2026, 9, 29, 10, 0),
                Priority.NORMAL, null));
        var created = proposals.createTyped(farm, actor, conversation, "work_task.create", "FARM", farm, command);
        var reloaded = proposals.findOwned(farm, actor, created.id());

        assertThat(reloaded.toolName()).isEqualTo("work_task.create");
        assertThat(reloaded.targetKind()).isEqualTo("FARM");
        assertThat(reloaded.targetId()).isEqualTo(farm);
        assertThat(reloaded.proposedChanges()).isEqualTo(command);
    }
}
