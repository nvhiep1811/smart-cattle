package com.smartcattle.core_service.integration.reporting;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.domain.reporting.repository.HerdReportRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.flyway.default-schema=phase3a_uc12_herd_verify",
        "spring.jpa.properties.hibernate.default_schema=phase3a_uc12_herd_verify",
        "spring.datasource.hikari.schema=phase3a_uc12_herd_verify",
        "spring.data.redis.database=15"})
@AutoConfigureMockMvc
@Transactional
class HerdReportIntegrationTest {
    private static final String REPORT = "/reports/herd";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;
    @Autowired HerdReportRepository reports;

    record Actor(UUID user, UUID farm, String bearer) { }

    private Actor owner() throws Exception {
        String name = "herd_" + UUID.randomUUID().toString().replace("-", "");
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
        String name = "herd_admin_" + UUID.randomUUID().toString().replace("-", "");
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

    @Test
    void scopedLookupPreservesNonLatinNamesAndFarmBoundaries() throws Exception {
        Actor actor = owner();
        batch(actor, "A");
        UUID target = batch(actor, "Lô 北 A");
        batch(owner(), "Lô 北 A");
        assertThat(reports.matchingActiveGroups(actor.farm(), "北 a"))
                .extracting(group -> group.id()).containsExactly(target);
    }

    private UUID barn(Actor actor, String name) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,?,1,'ACTIVE')",
                id, actor.farm(), name);
        return id;
    }

    private UUID batch(Actor actor, String name) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO production_batches(id,farm_id,name,start_date,status) VALUES (?,?,?,'2026-01-01','ACTIVE')",
                id, actor.farm(), name);
        return id;
    }

    private UUID cattle(Actor actor, UUID barn, UUID batch, String state, boolean deleted) {
        UUID id = UUID.randomUUID();
        Timestamp deletedAt = deleted ? Timestamp.from(Instant.parse("2026-01-01T00:00:00Z")) : null;
        jdbc.update("""
                INSERT INTO cattle(id,farm_id,code,breed,sex,birth_date,status,barn_id,production_batch_id,deleted_at)
                VALUES (?,?,?,'Brahman','MALE','2024-01-01',?,?,?,?)
                """, id, actor.farm(), "H" + id.toString().replace("-", ""), state, barn, batch, deletedAt);
        jdbc.update("""
                INSERT INTO cattle_intake_records(id,farm_id,cattle_id,source,entry_date,purchase_price,
                    initial_weight_kg,initial_health_status,created_by)
                VALUES (?,?,?,'Purchased','2026-01-01',100,200,'HEALTHY',?)
                """, UUID.randomUUID(), actor.farm(), id, actor.user());
        return id;
    }

    private JsonNode group(JsonNode groups, UUID id) {
        for (JsonNode group : groups) {
            if (id.toString().equals(group.path("id").asText())) return group;
        }
        throw new AssertionError("Missing location group " + id);
    }

    private JsonNode unassigned(JsonNode groups) {
        for (JsonNode group : groups) {
            if (group.path("unassigned").asBoolean()) return group;
        }
        throw new AssertionError("Missing explicit unassigned location group");
    }

    @Test
    void ownerGetsSnapshotWithLifecycleCountsAndActiveLocationGroups() throws Exception {
        Actor actor = owner();
        UUID barn = barn(actor, "North barn");
        UUID batch = batch(actor, "Winter batch");
        cattle(actor, barn, batch, "ACTIVE", false);
        cattle(actor, barn, batch, "SOLD", false);
        cattle(actor, barn, batch, "EXITED", false);

        JsonNode report = call(as(get(REPORT), actor), 200);

        assertThat(report.path("farmId").asText()).isEqualTo(actor.farm().toString());
        assertThat(report.path("generatedAt").asText()).isNotBlank();
        assertThat(report.path("totalCattleCount").asLong()).isEqualTo(3);
        assertThat(report.path("activeCattleCount").asLong()).isEqualTo(1);
        assertThat(report.path("soldCattleCount").asLong()).isEqualTo(1);
        assertThat(report.path("exitedCattleCount").asLong()).isEqualTo(1);
        assertThat(report.path("byBarn")).hasSize(1);
        assertThat(group(report.path("byBarn"), barn).path("cattleCount").asLong()).isEqualTo(1);
        assertThat(report.path("byProductionBatch")).hasSize(1);
        assertThat(group(report.path("byProductionBatch"), batch).path("cattleCount").asLong()).isEqualTo(1);
    }

    @Test
    void snapshotExcludesSoftDeletedCattleAndUsesExplicitUnassignedGroups() throws Exception {
        Actor actor = owner();
        UUID barn = barn(actor, "Deleted animal barn");
        UUID batch = batch(actor, "Deleted animal batch");
        cattle(actor, null, null, "ACTIVE", false);
        cattle(actor, barn, batch, "ACTIVE", true);

        JsonNode report = call(as(get(REPORT), actor), 200);

        assertThat(report.path("totalCattleCount").asLong()).isEqualTo(1);
        assertThat(report.path("activeCattleCount").asLong()).isEqualTo(1);
        assertThat(report.path("soldCattleCount").asLong()).isZero();
        assertThat(report.path("exitedCattleCount").asLong()).isZero();
        assertThat(report.path("byBarn")).hasSize(1);
        assertThat(unassigned(report.path("byBarn")).path("id").isNull()).isTrue();
        assertThat(unassigned(report.path("byBarn")).path("cattleCount").asLong()).isEqualTo(1);
        assertThat(report.path("byProductionBatch")).hasSize(1);
        assertThat(unassigned(report.path("byProductionBatch")).path("id").isNull()).isTrue();
        assertThat(unassigned(report.path("byProductionBatch")).path("cattleCount").asLong()).isEqualTo(1);
    }

    @Test
    void workerAdminAndForeignFarmCannotReadHerdReport() throws Exception {
        Actor actor = owner();
        Actor worker = worker(actor);
        Actor foreignOwner = owner();

        call(as(get(REPORT), worker), 403);
        call(as(get(REPORT), new Actor(foreignOwner.user(), actor.farm(), foreignOwner.bearer())), 403);
        mvc.perform(get(REPORT).header("Authorization", adminBearer()).header("X-Farm-Id", actor.farm()))
                .andExpect(status().isForbidden());
    }

    @Test
    void snapshotRejectsAnyQueryParameter() throws Exception {
        Actor actor = owner();

        call(as(get(REPORT + "?from=2026-01-01"), actor), 400);
        call(as(get(REPORT + "?unknown=one&unknown=two"), actor), 400);
    }

    @Test
    void snapshotFailsInsteadOfTruncatingOversizedLocationGroups() throws Exception {
        Actor actor = owner();
        int count = 1001;
        List<Object[]> barns = new ArrayList<>(count);
        List<Object[]> cattle = new ArrayList<>(count);
        List<Object[]> intakes = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            UUID barn = UUID.randomUUID();
            UUID cow = UUID.randomUUID();
            barns.add(new Object[]{barn, actor.farm(), "Bounded barn " + index});
            cattle.add(new Object[]{cow, actor.farm(), "H" + cow.toString().replace("-", ""), barn});
            intakes.add(new Object[]{UUID.randomUUID(), actor.farm(), cow, actor.user()});
        }
        jdbc.batchUpdate("INSERT INTO barns(id,farm_id,name,capacity,status) VALUES (?,?,?,1,'ACTIVE')", barns);
        jdbc.batchUpdate("""
                INSERT INTO cattle(id,farm_id,code,breed,sex,birth_date,status,barn_id)
                VALUES (?,?,?,'Brahman','MALE','2024-01-01','ACTIVE',?)
                """, cattle);
        jdbc.batchUpdate("""
                INSERT INTO cattle_intake_records(id,farm_id,cattle_id,source,entry_date,purchase_price,
                    initial_weight_kg,initial_health_status,created_by)
                VALUES (?,?,?,'Purchased','2026-01-01',100,200,'HEALTHY',?)
                """, intakes);

        call(as(get(REPORT), actor), 400);
    }
}
