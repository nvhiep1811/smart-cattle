package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.domain.agent.dialogue.AgentCattleCodeResolver;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import org.junit.jupiter.api.AfterAll;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.annotation.DirtiesContext;

import com.smartcattle.core_service.common.exception.AppException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Transactional
class AgentCattleCodeResolverIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();

    @DynamicPropertySource
    static void ownedSchema(DynamicPropertyRegistry registry) {
        SCHEMA.bind(registry);
    }

    @AfterAll
    static void cleanupSchema(@Autowired JdbcTemplate jdbc) {
        SCHEMA.drop(jdbc);
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired AgentCattleCodeResolver resolver;

    @Test
    void resolvesOnlyOneExactActiveCodeInSelectedFarm() {
        UUID farm = farm();
        UUID cow = cattle(farm, "BO-01", "ACTIVE", false);
        assertThat(resolver.resolve(farm, "BO-01", "Vệ sinh BO-01 03/10/2026 lúc 08:30")).isEqualTo(cow);
    }

    @Test
    void overlappingCodeSubstringDoesNotMakeExactTokenAmbiguous() {
        UUID farm = farm();
        cattle(farm, "BO-0", "ACTIVE", false);
        UUID exact = cattle(farm, "BO-01", "ACTIVE", false);
        assertThat(resolver.resolve(farm, "BO-01", "Vệ sinh BO-01 03/10/2026 lúc 08:30"))
                .isEqualTo(exact);
    }

    @Test
    void yearInDateIsNotAnExplicitMentionOfNumericCattleCode() {
        UUID farm = farm();
        UUID cow = cattle(farm, "2026", "ACTIVE", false);
        rejects(farm, "2026", "Vệ sinh chuồng ngày 03/10/2026 lúc 08:30");
        assertThat(resolver.resolve(farm, "2026", "Vệ sinh bò 2026 ngày 03/10/2026 lúc 08:30"))
                .isEqualTo(cow);
        UUID clockCode = cattle(farm, "08:30", "ACTIVE", false);
        rejects(farm, "08:30", "Vệ sinh chuồng ngày 03/10/2026 lúc 08:30");
        assertThat(resolver.resolve(farm, "08:30", "Vệ sinh bò 08:30 ngày 03/10/2026 lúc 08:30"))
                .isEqualTo(clockCode);
    }

    @Test
    void rejectsCrossFarmInactiveDeletedAndSecondMentionedCode() {
        UUID farm = farm();
        UUID other = farm();
        cattle(other, "BO-01", "ACTIVE", false);
        rejects(farm, "BO-01", "Vệ sinh BO-01");
        cattle(farm, "BO-02", "SOLD", false);
        rejects(farm, "BO-02", "Vệ sinh BO-02");
        cattle(farm, "BO-03", "ACTIVE", true);
        rejects(farm, "BO-03", "Vệ sinh BO-03");
        cattle(farm, "BO-01", "ACTIVE", false);
        cattle(farm, "BO-04", "ACTIVE", false);
        rejects(farm, "BO-01", "Vệ sinh BO-01 và BO-04");
    }

    @Test
    void rejectsSubstringOrDifferentCaseAsIdentityEvidence() {
        UUID farm = farm();
        cattle(farm, "BO-01", "ACTIVE", false);
        rejects(farm, "BO-01", "Vệ sinh XBO-01");
        rejects(farm, "BO-01", "Vệ sinh bo-01");
    }

    private void rejects(UUID farmId, String code, String source) {
        assertThatThrownBy(() -> resolver.resolve(farmId, code, source))
                .isInstanceOf(AppException.class)
                .hasMessageNotContaining("other");
    }

    private UUID farm() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,?)", id, "draft-" + id);
        return id;
    }

    private UUID cattle(UUID farm, String code, String status, boolean deleted) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO cattle(id,farm_id,code,breed,sex,birth_date,status,deleted_at) "
                        + "VALUES (?,?,?,'Brahman','MALE',DATE '2024-01-01',?," + (deleted ? "now()" : "NULL") + ")",
                id, farm, code, status);
        return id;
    }
}
