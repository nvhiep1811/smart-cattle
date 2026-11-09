package com.smartcattle.core_service.integration.farm;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.farm.FarmWorkerProfileTestFixture;
import com.smartcattle.core_service.testsupport.farm.FarmWorkerProfileTestFixture.Actor;

import tools.jackson.databind.JsonNode;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class WorkScheduleIntegrationTest extends FarmWorkerProfileTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void ownedSchema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    private static final String DAY = """
            {"startsAt":"06:00","endsAt":"18:00","breaks":[{"startsAt":"15:00","endsAt":"15:15"},
             {"startsAt":"11:00","endsAt":"13:00"}]}
            """;

    @Test void ownerSetsScheduleAndEveryActiveMemberReadsIt() throws Exception {
        Actor owner = owner(), worker = worker(owner);
        assertThat(read(worker, worker.farm(), 200).path("data").isNull()).isTrue();

        var saved = write(owner, owner.farm(), DAY, 200).path("data");
        assertThat(saved.path("startsAt").asText()).isEqualTo("06:00:00");
        assertThat(saved.path("breaks").get(0).path("startsAt").asText()).isEqualTo("11:00:00");
        assertThat(saved.path("breaks").get(1).path("endsAt").asText()).isEqualTo("15:15:00");
        assertThat(saved.path("updatedBy").asText()).isEqualTo(owner.user().toString());

        var seen = read(worker, worker.farm(), 200).path("data");
        assertThat(seen.path("endsAt").asText()).isEqualTo("18:00:00");
        assertThat(seen.path("breaks").size()).isEqualTo(2);

        write(owner, owner.farm(), """
                {"startsAt":"07:00","endsAt":"17:00","breaks":[]}
                """, 200);
        assertThat(read(worker, worker.farm(), 200).path("data").path("breaks").size()).isZero();
        assertThat(jdbc.queryForObject("select count(*) from farm_work_schedules where farm_id=?", Integer.class,
                owner.farm())).isEqualTo(1);
    }

    @Test void onlyTheSelectedFarmOwnerWrites() throws Exception {
        Actor owner = owner(), worker = worker(owner), foreign = owner();
        write(worker, worker.farm(), DAY, 403);
        write(foreign, owner.farm(), DAY, 403);
        read(foreign, owner.farm(), 403);
        mvc.perform(get("/farms/" + owner.farm() + "/work-schedule").header("Authorization", owner.bearer())
                .header("X-Farm-Id", foreign.farm())).andExpect(status().isBadRequest());
        mvc.perform(get("/farms/" + owner.farm() + "/work-schedule").header("X-Farm-Id", owner.farm()))
                .andExpect(status().isUnauthorized());
        jdbc.update("update farm_memberships set status='DISABLED' where id=?", worker.membership());
        read(worker, worker.farm(), 403);
        assertThat(jdbc.queryForObject("select count(*) from farm_work_schedules where farm_id=?", Integer.class,
                owner.farm())).isZero();
    }

    @Test void rejectsSchedulesThatDoNotFitOneDay() throws Exception {
        Actor owner = owner();
        for (String body : new String[]{
                "{}",
                "{\"startsAt\":\"18:00\",\"endsAt\":\"06:00\",\"breaks\":[]}",
                "{\"startsAt\":\"06:00\",\"endsAt\":\"06:00\",\"breaks\":[]}",
                "{\"startsAt\":\"06:00:30\",\"endsAt\":\"18:00\",\"breaks\":[]}",
                "{\"startsAt\":\"06:00\",\"endsAt\":\"18:00\"}",
                "{\"startsAt\":\"06:00\",\"endsAt\":\"18:00\",\"breaks\":[{\"startsAt\":\"05:00\",\"endsAt\":\"07:00\"}]}",
                "{\"startsAt\":\"06:00\",\"endsAt\":\"18:00\",\"breaks\":[{\"startsAt\":\"17:00\",\"endsAt\":\"18:00\"}]}",
                "{\"startsAt\":\"06:00\",\"endsAt\":\"18:00\",\"breaks\":[{\"startsAt\":\"11:00\",\"endsAt\":\"12:00\"},"
                        + "{\"startsAt\":\"11:30\",\"endsAt\":\"13:00\"}]}",
                "{\"startsAt\":\"06:00\",\"endsAt\":\"18:00\",\"breaks\":[{\"startsAt\":\"11:00\",\"endsAt\":\"12:00\"},"
                        + "{\"startsAt\":\"12:00\",\"endsAt\":\"13:00\"}]}",
                "{\"startsAt\":\"06:00\",\"endsAt\":\"18:00\",\"breaks\":[{\"startsAt\":\"12:00\",\"endsAt\":\"11:00\"}]}",
                "{\"startsAt\":\"06:00\",\"endsAt\":\"18:00\",\"breaks\":[" + "{\"startsAt\":\"07:00\",\"endsAt\":\"07:10\"},"
                        + "{\"startsAt\":\"08:00\",\"endsAt\":\"08:10\"},{\"startsAt\":\"09:00\",\"endsAt\":\"09:10\"},"
                        + "{\"startsAt\":\"10:00\",\"endsAt\":\"10:10\"},{\"startsAt\":\"11:00\",\"endsAt\":\"11:10\"}]}"}) {
            write(owner, owner.farm(), body, 400);
        }
        assertThat(jdbc.queryForObject("select count(*) from farm_work_schedules where farm_id=?", Integer.class,
                owner.farm())).isZero();
    }

    private JsonNode read(Actor actor, UUID farm, int expected) throws Exception {
        return json.readTree(mvc.perform(get("/farms/" + farm + "/work-schedule").header("Authorization", actor.bearer())
                .header("X-Farm-Id", farm)).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString());
    }

    /** One client address per actor: the PUT limit also counts per IP, and MockMvc shares one. */
    private JsonNode write(Actor actor, UUID farm, String body, int expected) throws Exception {
        return json.readTree(mvc.perform(put("/farms/" + farm + "/work-schedule").header("Authorization", actor.bearer())
                .with(r -> { r.setRemoteAddr(actor.user().toString()); return r; })
                .header("X-Farm-Id", farm).contentType("application/json").content(body))
                .andExpect(status().is(expected)).andReturn().getResponse().getContentAsString());
    }
}
