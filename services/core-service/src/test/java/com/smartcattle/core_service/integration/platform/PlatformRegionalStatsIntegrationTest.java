package com.smartcattle.core_service.integration.platform;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class PlatformRegionalStatsIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;

    private String bearer(boolean admin) {
        String name = "regional_" + UUID.randomUUID();
        User user = users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                .password("unused-test-hash").platformRole(admin ? PlatformRole.SUPER_ADMIN : null).build());
        return "Bearer " + tokens.generateToken(user);
    }

    private UUID farm(String code, String status, String when) {
        return farm("VN", code, status, when);
    }

    private UUID farm(String country, String code, String status, String when) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name,status,country_code,province_code,created_at) VALUES (?,?,?,?,?,?)",
                id, "region_" + id, status, country, code, Timestamp.from(Instant.parse(when)));
        return id;
    }

    private JsonNode data(String token, String from, String to) throws Exception {
        return json.readTree(mvc.perform(get("/admin/stats/regions").param("from", from).param("to", to)
                .header("Authorization", token)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("data");
    }

    private JsonNode dataWithScope(String token, String scope, String from, String to) throws Exception {
        return json.readTree(mvc.perform(get("/admin/stats/regions").param("scope", scope)
                .param("from", from).param("to", to).header("Authorization", token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
    }

    @Test void worldCountsCountriesAndUnknownWithoutLeakingIntoVietnamScope() throws Exception {
        String from = "2040-01-01T00:00:00Z", to = "2040-02-01T00:00:00Z";
        String token = bearer(true);
        JsonNode before = dataWithScope(token, "world", from, to);
        long vnBefore = countIfPresent(before, "VN", "totalFarms");
        long thBefore = countIfPresent(before, "TH", "totalFarms");
        long unknownBefore = countIfPresent(before, "UNKNOWN", "totalFarms");
        farm("VN", "15", "ACTIVE", "2040-01-05T00:00:00Z");
        farm("TH", null, "CLOSED", "2040-01-10T00:00:00Z");
        farm(null, null, "ACTIVE", "2040-01-15T00:00:00Z");
        JsonNode world = dataWithScope(token, "world", from, to);
        assertThat(item(world, "VN").path("totalFarms").asLong()).isEqualTo(vnBefore + 1);
        assertThat(item(world, "VN").path("subscriptionRevenueVnd").isIntegralNumber()).isTrue();
        assertThat(item(world, "TH").path("totalFarms").asLong()).isEqualTo(thBefore + 1);
        assertThat(item(world, "UNKNOWN").path("totalFarms").asLong()).isEqualTo(unknownBefore + 1);
        assertThat(countIfPresent(dataWithScope(token, "vn", from, to), "TH", "totalFarms")).isZero();
        assertThat(item(data(token, from, to), "15").path("newFarms").asLong())
                .isEqualTo(countIfPresent(dataWithScope(token, "vn", from, to), "15", "newFarms"));
    }

    private JsonNode item(JsonNode data, String code) {
        for (JsonNode item : data.path("items")) {
            if (code.equals(item.path("code").asText())) return item;
        }
        throw new AssertionError("Missing regional bucket " + code);
    }

    @Test void countsCurrentProvinceWithUnknownAndHalfOpenDateWindow() throws Exception {
        String from = "2040-01-01T00:00:00Z", to = "2040-02-01T00:00:00Z";
        String token = bearer(true);
        JsonNode before = data(token, from, to);
        long before15 = countIfPresent(before, "15", "totalFarms");
        long before52 = countIfPresent(before, "52", "totalFarms");
        long beforeUnknown = countIfPresent(before, "UNKNOWN", "totalFarms");
        long new15 = countIfPresent(before, "15", "newFarms");
        long new52 = countIfPresent(before, "52", "newFarms");
        long newUnknown = countIfPresent(before, "UNKNOWN", "newFarms");

        UUID moving = farm("52", "CLOSED", "2039-12-31T23:59:59Z");
        farm("15", "ACTIVE", "2040-01-15T00:00:00Z");
        farm("15", "SUSPENDED", to);
        farm(null, "ACTIVE", "2040-01-20T00:00:00Z");
        JsonNode result = data(token, from, to);
        assertThat(result.path("from").asText()).isEqualTo(from);
        assertThat(result.path("to").asText()).isEqualTo(to);
        assertThat(item(result, "15").path("totalFarms").asLong()).isEqualTo(before15 + 2);
        assertThat(item(result, "15").path("newFarms").asLong()).isEqualTo(new15 + 1);
        assertThat(item(result, "52").path("totalFarms").asLong()).isEqualTo(before52 + 1);
        assertThat(item(result, "52").path("newFarms").asLong()).isEqualTo(new52);
        assertThat(item(result, "UNKNOWN").path("totalFarms").asLong()).isEqualTo(beforeUnknown + 1);
        assertThat(item(result, "UNKNOWN").path("newFarms").asLong()).isEqualTo(newUnknown + 1);
        assertThat(item(result, "UNKNOWN").path("name").asText()).isEqualTo("Chưa xác định");

        jdbc.update("UPDATE farms SET province_code='15' WHERE id=?", moving);
        JsonNode moved = data(token, from, to);
        assertThat(item(moved, "15").path("totalFarms").asLong()).isEqualTo(before15 + 3);
        assertThat(countIfPresent(moved, "52", "totalFarms")).isEqualTo(before52);
    }

    private long countIfPresent(JsonNode data, String code, String field) {
        for (JsonNode item : data.path("items")) {
            if (code.equals(item.path("code").asText())) return item.path(field).asLong();
        }
        return 0;
    }

    @Test void onlyAdminCanReadAndWindowMustBeBounded() throws Exception {
        mvc.perform(get("/admin/stats/regions")).andExpect(status().isUnauthorized());
        mvc.perform(get("/admin/stats/regions").header("Authorization", bearer(false)))
                .andExpect(status().isForbidden());
        String admin = bearer(true);
        mvc.perform(get("/admin/stats/regions").header("Authorization", admin))
                .andExpect(status().isOk());
        mvc.perform(get("/admin/stats/regions").param("from", "2040-01-01T00:00:00Z")
                .header("Authorization", admin)).andExpect(status().isBadRequest());
        mvc.perform(get("/admin/stats/regions").param("from", "2040-02-01T00:00:00Z")
                .param("to", "2040-01-01T00:00:00Z").header("Authorization", admin))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/admin/stats/regions").param("from", "2040-01-01T00:00:00Z")
                .param("to", "2041-02-01T00:00:00Z").header("Authorization", admin))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/admin/stats/regions").param("from", "not-an-instant")
                .param("to", "2040-02-01T00:00:00Z").header("Authorization", admin))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/admin/stats/regions").param("scope", "invalid")
                .header("Authorization", admin)).andExpect(status().isBadRequest());
    }
}
