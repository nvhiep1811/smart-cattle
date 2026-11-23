package com.smartcattle.core_service.integration.ai;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.ai_settings.service.AiInvocationCoordinator;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.ai_settings.dto.FarmAiDtos.Mode;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import java.util.List;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

class AiInvocationAuthorizationIntegrationTest extends AiMeteredAgentHttpTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @AfterEach void clearIdentity() { SecurityContextHolder.clearContext(); }
    @Autowired AiInvocationCoordinator coordinator;
    @Autowired UserRepository users;
    private void identity() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(users.findById(actor.user()).orElseThrow(), null, List.of()));
    }
    @Test void originalIdentityAndCurrentDatabaseVersionAreRequired() {
        identity(); var context = coordinator.begin(actor.farm(), actor.user());
        assertThat(context.mode()).isEqualTo(Mode.PLATFORM); coordinator.requireCurrent(context, null);
        assertThatThrownBy(() -> coordinator.begin(actor.farm(), UUID.randomUUID())).isInstanceOf(AppException.class);
        jdbc.update("UPDATE users SET token_version=token_version+1 WHERE id=?", actor.user());
        assertThatThrownBy(() -> coordinator.requireCurrent(context, null)).isInstanceOf(AppException.class);
    }
    @Test void roleAndPolicyChangesDoNotRefreshTheExistingPayerSnapshot() {
        identity(); var context = coordinator.begin(actor.farm(), actor.user());
        jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER' WHERE farm_id=? AND user_id=?", actor.farm(), actor.user());
        assertThatThrownBy(() -> coordinator.requireCurrent(context, null)).isInstanceOf(AppException.class);
        jdbc.update("UPDATE farm_memberships SET farm_role='FARM_OWNER' WHERE farm_id=? AND user_id=?", actor.farm(), actor.user());
        jdbc.update("INSERT INTO farm_ai_policies(farm_id,mode,revision,updated_by) VALUES (?,'PLATFORM',1,?)", actor.farm(), actor.user());
        assertThatThrownBy(() -> coordinator.requireCurrent(context, null)).isInstanceOf(AppException.class);
        assertThat(context.policyRevision()).isZero();
    }
    @Test void disabledMembershipAndFarmAreDeniedWithoutNetwork() {
        identity(); var context = coordinator.begin(actor.farm(), actor.user());
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?", actor.farm(), actor.user());
        assertThatThrownBy(() -> coordinator.requireCurrent(context, null)).isInstanceOf(AppException.class);
        jdbc.update("UPDATE farm_memberships SET status='ACTIVE' WHERE farm_id=? AND user_id=?", actor.farm(), actor.user());
        jdbc.update("UPDATE farms SET status='SUSPENDED' WHERE id=?", actor.farm());
        assertThatThrownBy(() -> coordinator.requireCurrent(context, null)).isInstanceOf(AppException.class);
    }
}
