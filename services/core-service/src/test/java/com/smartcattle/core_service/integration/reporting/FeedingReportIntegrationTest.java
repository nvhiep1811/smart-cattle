package com.smartcattle.core_service.integration.reporting;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.flyway.default-schema=phase3a_uc12_feeding_verify",
        "spring.jpa.properties.hibernate.default_schema=phase3a_uc12_feeding_verify",
        "spring.datasource.hikari.schema=phase3a_uc12_feeding_verify",
        "spring.data.redis.database=15"})
@AutoConfigureMockMvc
@Transactional
class FeedingReportIntegrationTest {
    private static final String REPORT = "/reports/feeding";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;

    record Actor(UUID user, UUID farm, String bearer) { }

    private Actor owner() throws Exception {
        String name = "feeding_report_" + UUID.randomUUID().toString().replace("-", "");
        String body = mvc.perform(post("/test/farms")
                        .with(request -> { request.setRemoteAddr(name); return request; })
                        .contentType("application/json")
                        .content(json.writeValueAsString(Map.of("username", name,
                                "email", name + "@example.test", "password", "StrongPass!123",
                                "farmName", name))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        JsonNode data = json.readTree(body).path("data");
        return new Actor(UUID.fromString(data.at("/user/id").asText()),
                UUID.fromString(data.at("/user/memberships/0/farmId").asText()),
                "Bearer " + data.path("token").asText());
    }

    private Actor worker(Actor owner) throws Exception {
        Actor identity = owner();
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FIELD_WORKER','ACTIVE')",
                UUID.randomUUID(), owner.farm(), identity.user());
        return new Actor(identity.user(), owner.farm(), identity.bearer());
    }

    private String adminBearer() {
        String name = "feeding_admin_" + UUID.randomUUID().toString().replace("-", "");
        User admin = users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                .password("unused-test-hash").platformRole(PlatformRole.SUPER_ADMIN).build());
        return "Bearer " + tokens.generateToken(admin);
    }

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request, Actor actor) {
        return request.header("Authorization", actor.bearer()).header("X-Farm-Id", actor.farm());
    }

    private JsonNode call(MockHttpServletRequestBuilder request, int expected) throws Exception {
        String body = mvc.perform(request).andExpect(status().is(expected)).andReturn()
                .getResponse().getContentAsString();
        return json.readTree(body).path("data");
    }

    private UUID barn(Actor actor) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,?,10,'ACTIVE')",
                id, actor.farm(), "Report barn " + id);
        return id;
    }

    private UUID feedType(Actor actor, String name, String unit, BigDecimal kgPerUnit, BigDecimal price) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO feed_types(id,farm_id,name,unit,kg_per_unit,reference_price,status)
                VALUES (?,?,?,?,? ,?,'ACTIVE')
                """, id, actor.farm(), name, unit, kgPerUnit, price);
        return id;
    }

    private UUID log(Actor actor, UUID barn, UUID feedType, String fedAt, BigDecimal quantity,
                     String unit, BigDecimal unitPrice, BigDecimal quantityKg, BigDecimal cost, String state) {
        UUID id = UUID.randomUUID();
        String voidReason = "VOIDED".equals(state) ? "Test correction" : null;
        UUID voidedBy = "VOIDED".equals(state) ? actor.user() : null;
        Timestamp voidedAt = "VOIDED".equals(state) ? Timestamp.valueOf("2026-06-05 00:00:00") : null;
        jdbc.update("""
                INSERT INTO daily_feed_logs(id,farm_id,barn_id,feed_type_id,fed_at,quantity,unit,unit_price,
                    quantity_kg,cost_amount,status,void_reason,voided_by,voided_at,created_by)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """, id, actor.farm(), barn, feedType, Timestamp.valueOf(fedAt), quantity, unit, unitPrice,
                quantityKg, cost, state, voidReason, voidedBy, voidedAt, actor.user());
        return id;
    }

    private JsonNode group(JsonNode groups, UUID feedType, String unit) {
        for (JsonNode group : groups) {
            if (feedType.toString().equals(group.path("feedTypeId").asText())
                    && unit.equals(group.path("unit").asText())) return group;
        }
        throw new AssertionError("Missing feed type/unit group " + feedType + "/" + unit);
    }

    @Test
    void feedingReportExcludesVoidedLogsAndUsesCostSnapshots() throws Exception {
        Actor actor = owner();
        UUID barn = barn(actor);
        UUID hay = feedType(actor, "Hay", "bale", new BigDecimal("10"), new BigDecimal("25"));
        log(actor, barn, hay, "2026-02-01 08:00:00", new BigDecimal("2"), "bale",
                new BigDecimal("25"), new BigDecimal("20"), new BigDecimal("50"), "ACTIVE");
        log(actor, barn, hay, "2026-02-02 08:00:00", new BigDecimal("3"), "bale",
                new BigDecimal("25"), new BigDecimal("30"), new BigDecimal("75"), "ACTIVE");
        log(actor, barn, hay, "2026-02-03 08:00:00", new BigDecimal("7"), "bale",
                new BigDecimal("25"), new BigDecimal("70"), new BigDecimal("175"), "VOIDED");
        jdbc.update("UPDATE feed_types SET name='Hay, updated',unit='sack',kg_per_unit=99,reference_price=900 WHERE id=?", hay);

        JsonNode report = call(as(get(REPORT + "?from=2026-02-01&to=2026-03-01"), actor), 200);

        assertThat(report.path("activeLogCount").asLong()).isEqualTo(2);
        assertThat(report.path("totalCost").decimalValue()).isEqualByComparingTo("125");
        assertThat(report.path("byFeedType")).hasSize(1);
        JsonNode totals = group(report.path("byFeedType"), hay, "bale");
        assertThat(totals.path("currentName").asText()).isEqualTo("Hay, updated");
        assertThat(totals.path("totalQuantity").decimalValue()).isEqualByComparingTo("5");
        assertThat(totals.path("knownQuantityKg").decimalValue()).isEqualByComparingTo("50");
        assertThat(totals.path("totalCost").decimalValue()).isEqualByComparingTo("125");
        assertThat(report.at("/logs/items")).hasSize(2);
        assertThat(report.at("/logs/items/0/unit").asText()).isEqualTo("bale");
        assertThat(report.at("/logs/items/0/unitPrice").decimalValue()).isEqualByComparingTo("25");
    }

    @Test
    void feedingReportGroupsByFeedTypeAndRecordedUnit() throws Exception {
        Actor actor = owner();
        UUID barn = barn(actor);
        UUID hay = feedType(actor, "Hay", "bag", new BigDecimal("5"), new BigDecimal("10"));
        UUID silage = feedType(actor, "Silage", "kg", BigDecimal.ONE, new BigDecimal("3"));
        log(actor, barn, hay, "2026-02-01 08:00:00", new BigDecimal("2"), "bag",
                new BigDecimal("10"), new BigDecimal("10"), new BigDecimal("20"), "ACTIVE");
        log(actor, barn, hay, "2026-02-01 09:00:00", new BigDecimal("4"), "kg",
                new BigDecimal("2"), new BigDecimal("4"), new BigDecimal("8"), "ACTIVE");
        log(actor, barn, silage, "2026-02-01 10:00:00", new BigDecimal("3"), "kg",
                new BigDecimal("3"), new BigDecimal("3"), new BigDecimal("9"), "ACTIVE");

        JsonNode report = call(as(get(REPORT + "?from=2026-02-01&to=2026-02-02"), actor), 200);

        assertThat(report.path("byFeedType")).hasSize(3);
        assertThat(group(report.path("byFeedType"), hay, "bag").path("totalQuantity").decimalValue())
                .isEqualByComparingTo("2");
        assertThat(group(report.path("byFeedType"), hay, "kg").path("totalQuantity").decimalValue())
                .isEqualByComparingTo("4");
        assertThat(group(report.path("byFeedType"), silage, "kg").path("totalQuantity").decimalValue())
                .isEqualByComparingTo("3");
    }

    @Test
    void feedingReportMakesUnknownKilogramConversionExplicit() throws Exception {
        Actor actor = owner();
        UUID barn = barn(actor);
        UUID feedType = feedType(actor, "Unknown unit", "sack", null, BigDecimal.ZERO);
        log(actor, barn, feedType, "2026-02-01 08:00:00", new BigDecimal("2"), "sack",
                BigDecimal.ZERO, null, BigDecimal.ZERO, "ACTIVE");

        JsonNode report = call(as(get(REPORT + "?from=2026-02-01&to=2026-02-02"), actor), 200);

        JsonNode totals = group(report.path("byFeedType"), feedType, "sack");
        assertThat(totals.path("knownQuantityKg").decimalValue()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(totals.path("convertedLogCount").asLong()).isZero();
        assertThat(totals.path("unconvertedLogCount").asLong()).isEqualTo(1);
        assertThat(report.at("/logs/items/0/quantityKg").isNull()).isTrue();
    }

    @Test
    void feedingReportUsesHalfOpenPeriodAndPagesLogs() throws Exception {
        Actor actor = owner();
        UUID barn = barn(actor);
        UUID feedType = feedType(actor, "Feed", "kg", BigDecimal.ONE, BigDecimal.ONE);
        UUID before = log(actor, barn, feedType, "2026-05-31 23:59:59", BigDecimal.ONE, "kg",
                BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, "ACTIVE");
        log(actor, barn, feedType, "2026-06-01 00:00:00", BigDecimal.ONE, "kg",
                BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, "ACTIVE");
        UUID latest = log(actor, barn, feedType, "2026-06-02 23:59:59", BigDecimal.ONE, "kg",
                BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, "ACTIVE");
        log(actor, barn, feedType, "2026-06-03 00:00:00", BigDecimal.ONE, "kg",
                BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, "ACTIVE");

        JsonNode report = call(as(get(REPORT + "?from=2026-06-01&to=2026-06-03&size=1"), actor), 200);

        assertThat(report.path("activeLogCount").asLong()).isEqualTo(2);
        assertThat(report.at("/logs/page/totalElements").asLong()).isEqualTo(2);
        assertThat(report.at("/logs/items")).hasSize(1);
        assertThat(report.at("/logs/items/0/id").asText()).isEqualTo(latest.toString());
        assertThat(report.at("/logs/items/0/id").asText()).isNotEqualTo(before.toString());
    }

    @Test
    void feedingReportRejectsInvalidPeriodAndPaging() throws Exception {
        Actor actor = owner();
        assertInvalid(actor, "?from=2026-01-01&to=2026-02-01&from=2026-01-02");
        assertInvalid(actor, "?from=2026-01-01&to=2026-02-01&unknown=x");
        assertInvalid(actor, "?from=2026-01-01");
        assertInvalid(actor, "?from=not-a-date&to=2026-02-01");
        assertInvalid(actor, "?from=2026-02-01&to=2026-01-01");
        assertInvalid(actor, "?from=2026-01-01&to=2027-01-03");
        assertInvalid(actor, "?from=2026-01-01&to=2026-02-01&page=-1");
        assertInvalid(actor, "?from=2026-01-01&to=2026-02-01&size=51");
    }

    @Test
    void feedingReportFailsInsteadOfTruncatingOversizedGroups() throws Exception {
        Actor actor = owner();
        UUID barn = barn(actor);
        int count = 1_001;
        List<Object[]> feeds = new ArrayList<>(count);
        List<Object[]> logs = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            UUID feed = UUID.randomUUID();
            UUID log = UUID.randomUUID();
            feeds.add(new Object[]{feed, actor.farm(), "Group " + index});
            logs.add(new Object[]{log, actor.farm(), barn, feed, actor.user()});
        }
        jdbc.batchUpdate("""
                INSERT INTO feed_types(id,farm_id,name,unit,kg_per_unit,reference_price,status)
                VALUES (?,?,?,'kg',1,1,'ACTIVE')
                """, feeds);
        jdbc.batchUpdate("""
                INSERT INTO daily_feed_logs(id,farm_id,barn_id,feed_type_id,fed_at,quantity,unit,unit_price,
                    quantity_kg,cost_amount,status,created_by)
                VALUES (?,?,?,?, '2026-02-01 08:00:00',1,'kg',1,1,1,'ACTIVE',?)
                """, logs);

        call(as(get(REPORT + "?from=2026-02-01&to=2026-03-01"), actor), 400);
    }

    @Test
    void workerForeignFarmAndAdministratorAreDenied() throws Exception {
        Actor actor = owner();
        Actor worker = worker(actor);
        Actor foreignOwner = owner();
        String query = "?from=2026-01-01&to=2026-02-01";

        mvc.perform(as(get(REPORT + query), worker)).andExpect(status().isForbidden());
        mvc.perform(as(get(REPORT + query),
                        new Actor(foreignOwner.user(), actor.farm(), foreignOwner.bearer())))
                .andExpect(status().isForbidden());
        mvc.perform(get(REPORT + query).header("Authorization", adminBearer()).header("X-Farm-Id", actor.farm()))
                .andExpect(status().isForbidden());
    }

    private void assertInvalid(Actor actor, String query) throws Exception {
        mvc.perform(as(get(REPORT + query), actor)).andExpect(status().isBadRequest());
    }
}
