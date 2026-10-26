package com.smartcattle.core_service.integration.farm;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.farm.MultiFarmTestFixture;
import com.smartcattle.core_service.testsupport.farm.MultiFarmTestFixture.Actor;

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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "app.farm-creation.enabled=false")
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class MultiFarmCreationDisabledIntegrationTest extends MultiFarmTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @Test void disabledCreationDoesNotAffectReadingExistingFarmsOrMutateAnything() throws Exception {
        Actor actor = actor("FARM_OWNER");
        create(actor, UUID.randomUUID().toString(), "{\"name\":\"Disabled\"}")
                .andExpect(status().isServiceUnavailable());
        mvc.perform(get("/farms").header("Authorization", actor.bearer())).andExpect(status().isOk());
        assertThat(owned(actor)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_creation_receipts", Integer.class)).isZero();
    }
}
