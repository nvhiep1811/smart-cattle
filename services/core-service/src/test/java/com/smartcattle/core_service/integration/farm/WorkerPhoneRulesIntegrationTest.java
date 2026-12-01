package com.smartcattle.core_service.integration.farm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.smartcattle.core_service.domain.farm.service.FarmWorkerInvitationService;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.farm.FarmWorkerProfileTestFixture;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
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

/**
 * One rule for phone numbers (PhoneNumbers): a worker's phone — also their login — is a Vietnamese mobile kept as
 * 0xxxxxxxxx however it was typed; logging in with the number written another way finds the same account; a
 * relative needs a name and a Vietnamese mobile or landline; a worker is at least 15 when they start.
 */
@SpringBootTest(properties = {
        "app.farm.existing-worker-invitations-enabled=false",
        "app.email.public-web-origin=https://smartcattle.test",
        "app.email.outbox.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class WorkerPhoneRulesIntegrationTest extends FarmWorkerProfileTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired FarmWorkerInvitationService invitations;

    /** A fresh Vietnamese mobile, national form. */
    private static String mobile() {
        return "09" + String.format("%08d", ThreadLocalRandom.current().nextInt(100_000_000));
    }

    private ResultActions create(Actor owner, Map<String, Object> body) throws Exception {
        var request = new HashMap<String, Object>(body);
        request.put("activation", "CODE");
        return mvc.perform(post("/farms/{farm}/workers", owner.farm())
                .with(r -> { r.setRemoteAddr(UUID.randomUUID().toString()); return r; })
                .header("Authorization", owner.bearer()).header("X-Farm-Id", owner.farm())
                .contentType("application/json").content(json.writeValueAsString(request)));
    }

    private ResultActions login(String typed, String password) throws Exception {
        return mvc.perform(post("/auth/login")
                .with(r -> { r.setRemoteAddr(UUID.randomUUID().toString()); return r; })
                .contentType("application/json")
                .content(json.writeValueAsString(Map.of("usernameOrEmail", typed, "password", password))));
    }

    @Test
    void aPhoneTypedAsPeopleWriteItIsKeptNationallyAndLogsInHoweverItIsWritten() throws Exception {
        Actor owner = owner();
        String national = mobile();
        String spaced = "+84 " + national.substring(1, 4) + " " + national.substring(4, 7) + " " + national.substring(7);
        JsonNode data = json.readTree(create(owner, Map.of("displayName", "Phone Worker", "phone", spaced))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        UUID membership = UUID.fromString(data.path("id").asString());
        assertThat(jdbc.queryForObject("select phone from farm_worker_profiles where membership_id=?", String.class,
                membership)).isEqualTo(national);
        assertThat(jdbc.queryForObject("select username from users where id=?", String.class,
                UUID.fromString(data.path("userId").asString()))).isEqualTo(national);

        invitations.acceptCode(data.at("/activationCode/code").asString(), "WorkerPhonePass123!");
        login(national, "WorkerPhonePass123!").andExpect(status().isOk());
        login(spaced, "WorkerPhonePass123!").andExpect(status().isOk());
        login("84" + national.substring(1), "WorkerPhonePass123!").andExpect(status().isOk());
        login(national.substring(0, 4) + "." + national.substring(4, 7) + "." + national.substring(7),
                "WorkerPhonePass123!").andExpect(status().isOk());
        login(spaced, "WrongPass123!").andExpect(status().isUnauthorized());
    }

    @Test
    void notAVietnameseMobileIsRefusedAndNamedAsThePhone() throws Exception {
        Actor owner = owner();
        for (String bad : new String[] {"123456789", "999999999999999", "0112345678", "+12025550123"}) {
            String body = create(owner, Map.of("displayName", "Bad Phone", "phone", bad))
                    .andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString();
            assertThat(json.readTree(body).path("message").asString()).as(bad).containsIgnoringCase("phone");
        }
    }

    @Test
    void aRelativeNeedsANameAndAVietnameseNumberWhichMayBeALandline() throws Exception {
        Actor owner = owner();
        create(owner, Map.of("displayName", "No Name Relative", "phone", mobile(), "emergencyPhone", "0912345678"))
                .andExpect(status().isBadRequest());
        create(owner, Map.of("displayName", "No Phone Relative", "phone", mobile(), "emergencyName", "Mẹ"))
                .andExpect(status().isBadRequest());
        create(owner, Map.of("displayName", "Bad Relative", "phone", mobile(), "emergencyName", "Mẹ",
                "emergencyPhone", "12345")).andExpect(status().isBadRequest());
        JsonNode ok = json.readTree(create(owner, Map.of("displayName", "Landline Relative", "phone", mobile(),
                        "emergencyName", "Mẹ", "emergencyPhone", "+84 263 3123 456"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        assertThat(jdbc.queryForObject("select emergency_phone from farm_worker_profiles where membership_id=?",
                String.class, UUID.fromString(ok.path("id").asString()))).isEqualTo("02633123456");
    }

    @Test
    void aWorkerIsAtLeastFifteenWhenTheyStart() throws Exception {
        Actor owner = owner();
        LocalDate start = LocalDate.of(2026, 9, 1);
        create(owner, Map.of("displayName", "Too Young", "phone", mobile(), "startDate", start.toString(),
                "birthDate", start.minusYears(15).plusDays(1).toString())).andExpect(status().isBadRequest());
        create(owner, Map.of("displayName", "Just Fifteen", "phone", mobile(), "startDate", start.toString(),
                "birthDate", start.minusYears(15).toString())).andExpect(status().isCreated());
        create(owner, Map.of("displayName", "Ancient", "phone", mobile(), "birthDate", "1899-12-31"))
                .andExpect(status().isBadRequest());
    }
}
