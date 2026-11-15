package com.smartcattle.core_service.integration.farm;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.farm.FarmWorkerProfileTestFixture;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class FarmListingSessionIntegrationTest extends FarmWorkerProfileTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @Test void signedOutFarmIsFilteredBeforePagingAndDoesNotHideOtherPermittedFarms() throws Exception {
        Actor revoked = owner(), first = owner(), second = owner(), worker = worker(revoked);
        actor(worker.user(), first.farm(), "FIELD_WORKER");
        actor(worker.user(), second.farm(), "FIELD_WORKER");
        jdbc.update("UPDATE farms SET created_at=TIMESTAMPTZ '2020-01-01 00:00:00Z' WHERE id=?", revoked.farm());
        jdbc.update("UPDATE farms SET created_at=TIMESTAMPTZ '2020-01-02 00:00:00Z' WHERE id=?", first.farm());
        jdbc.update("UPDATE farms SET created_at=TIMESTAMPTZ '2020-01-03 00:00:00Z' WHERE id=?", second.farm());
        mvc.perform(postSignOut(revoked, worker)).andExpect(status().isOk());

        assertPage(worker.bearer(), 0, List.of(first.farm()), 2);
        assertPage(worker.bearer(), 1, List.of(second.farm()), 2);
        assertPage(worker.bearer(), 2, List.of(), 2);
        mvc.perform(get("/farms").header("Authorization", worker.bearer())
                        .header("X-Authentication-Origin-Generation", Long.MAX_VALUE))
                .andExpect(status().isOk()).andExpect(result -> assertThat(result.getResponse().getContentAsString())
                        .doesNotContain(revoked.farm().toString()));
        mvc.perform(get("/barns").header("Authorization", worker.bearer()).header("X-Farm-Id", revoked.farm()))
                .andExpect(status().isForbidden());

        // A newer account counter alone must not upgrade the generation carried by the old bearer.
        jdbc.update("UPDATE users SET authentication_generation=authentication_generation+1 WHERE id=?", worker.user());
        assertPage(worker.bearer(), 0, List.of(first.farm()), 2);
        String fresh = "Bearer " + jwt.generateToken(users.findById(worker.user()).orElseThrow(), 1);
        assertPage(fresh, 0, List.of(revoked.farm()), 3);
    }

    @Test void allRevokedMembershipsReturnAnEmptySuccessfulPageWithoutFarmDetails() throws Exception {
        Actor owner = owner(), worker = worker(owner);
        mvc.perform(postSignOut(owner, worker)).andExpect(status().isOk());
        assertPage(worker.bearer(), 0, List.of(), 0);
    }

    @Test void disabledMembershipSuspendedFarmAndUnrelatedFarmNeverEnterCountOrPage() throws Exception {
        Actor valid = owner(), disabled = owner(), suspended = owner(), worker = worker(valid);
        Actor disabledWorker = actor(worker.user(), disabled.farm(), "FIELD_WORKER");
        actor(worker.user(), suspended.farm(), "FIELD_WORKER");
        owner(); // No membership at all.
        jdbc.update("UPDATE farm_memberships SET status='DISABLED',version=version+1 WHERE id=?", disabledWorker.membership());
        jdbc.update("UPDATE farms SET status='SUSPENDED' WHERE id=?", suspended.farm());
        assertPage(worker.bearer(), 0, List.of(valid.farm()), 1);
    }

    private MockHttpServletRequestBuilder postSignOut(Actor owner, Actor worker) {
        return post(
                        "/farms/{farm}/workers/{member}/sign-out", owner.farm(), worker.membership())
                .header("Authorization", owner.bearer()).header("X-Farm-Id", owner.farm());
    }

    private void assertPage(String bearer, int page, List<UUID> farms, long total) throws Exception {
        String response = mvc.perform(get("/farms").header("Authorization", bearer)
                        .param("page", Integer.toString(page)).param("size", "1"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode data = json.readTree(response).path("data");
        assertThat(data.path("items").valueStream().map(row -> UUID.fromString(row.path("id").asString())).toList())
                .containsExactlyElementsOf(farms);
        assertThat(data.at("/page/totalElements").asLong()).isEqualTo(total);
        assertThat(data.at("/page/totalPages").asLong()).isEqualTo(total);
    }
}
