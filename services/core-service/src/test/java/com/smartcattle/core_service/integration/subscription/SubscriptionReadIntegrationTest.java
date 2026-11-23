package com.smartcattle.core_service.integration.subscription;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionReadRepository;
import com.smartcattle.core_service.domain.subscription.repository.DefaultSubscriptionRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class SubscriptionReadIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager entities;
    @Autowired SubscriptionReadRepository subscriptions;
    @Autowired DefaultSubscriptionRepository defaults;

    record Actor(UUID user, UUID farm, String token) {
        String route() { return "/farms/" + farm + "/subscription/active"; }
    }

    private Actor actor() throws Exception {
        String name = "sub_" + UUID.randomUUID().toString().replace("-", "");
        JsonNode data = json.readTree(mvc.perform(post("/test/farms")
                .with(r -> { r.setRemoteAddr(name); return r; })
                .contentType("application/json").content(json.writeValueAsString(Map.of(
                        "username", name, "email", name + "@example.test", "password", "StrongPass!123", "farmName", "Subscription farm"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        return new Actor(UUID.fromString(data.path("user").path("id").asText()),
                UUID.fromString(data.path("user").path("memberships").get(0).path("farmId").asText()),
                "Bearer " + data.path("token").asText());
    }

    @Test void returnsDefaultSubscriptionForOwner() throws Exception {
        var a = actor();
        mvc.perform(get(a.route()).header("Authorization", a.token()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.farmId").value(a.farm().toString()))
                .andExpect(jsonPath("$.data.planCode").value("DEFAULT"))
                .andExpect(jsonPath("$.data.autoRenew").value(false))
                .andExpect(jsonPath("$.data.expiresAt").isEmpty());
    }

    @Test void defaultEnrollmentUsesTheApplicationClockAndIsImmediatelyReadable() {
        UUID farm = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Default enrollment clock fixture')", farm);
        Instant before = Instant.now().truncatedTo(ChronoUnit.MICROS);
        defaults.enroll(farm);
        Instant after = Instant.now();
        Instant stored = jdbc.queryForObject("SELECT started_at FROM farm_subscriptions WHERE farm_id=?", Timestamp.class, farm).toInstant();
        assertThat(stored).as("default start shares the application clock used by subscription lookup")
                .isBetween(before, after);
        assertThat(subscriptions.findActive(farm, after)).isPresent();
    }

    @Test void defaultEnrollmentRemainsReadableWhenDatabaseClockIsAheadOfApplicationClock() {
        UUID farm = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Clock skew fixture')", farm);
        Instant applicationNow = Instant.now().minusSeconds(3).truncatedTo(ChronoUnit.MICROS);
        // Mock only the application clock boundary; PostgreSQL and repository reads remain real.
        try (var clock = mockStatic(Instant.class, CALLS_REAL_METHODS)) {
            clock.when(Instant::now).thenReturn(applicationNow);
            defaults.enroll(farm);
            assertThat(subscriptions.findActive(farm, applicationNow)).isPresent();
        }
    }

    @Test void rejectsAnonymousOtherOwnerAndMismatchedSelector() throws Exception {
        var a = actor(); var b = actor();
        mvc.perform(get(a.route())).andExpect(status().isUnauthorized());
        mvc.perform(get(a.route()).header("Authorization", b.token())).andExpect(status().isForbidden());
        mvc.perform(get(a.route()).header("Authorization", a.token()).header("X-Farm-Id", b.farm()))
                .andExpect(status().isBadRequest());
    }

    @Test void rejectsWorkerAndDisabledMembership() throws Exception {
        var a = actor();
        jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER' WHERE user_id=?", a.user());
        entities.clear();
        mvc.perform(get(a.route()).header("Authorization", a.token())).andExpect(status().isForbidden());
        jdbc.update("UPDATE farm_memberships SET farm_role='FARM_OWNER',status='DISABLED' WHERE user_id=?", a.user());
        entities.clear();
        mvc.perform(get(a.route()).header("Authorization", a.token())).andExpect(status().isForbidden());
    }

    @Test void excludesExpiredFutureAndCancelledSubscriptions() throws Exception {
        var a = actor();
        jdbc.update("UPDATE farm_subscriptions SET started_at='2020-01-01Z',expires_at='2021-01-01Z' WHERE farm_id=?", a.farm());
        mvc.perform(get(a.route()).header("Authorization", a.token())).andExpect(status().isOk()).andExpect(jsonPath("$.data").isEmpty());
        jdbc.update("UPDATE farm_subscriptions SET started_at='2099-01-01Z',expires_at=NULL WHERE farm_id=?", a.farm());
        mvc.perform(get(a.route()).header("Authorization", a.token())).andExpect(status().isOk()).andExpect(jsonPath("$.data").isEmpty());
        jdbc.update("UPDATE farm_subscriptions SET started_at='2020-01-01Z',status='CANCELLED' WHERE farm_id=?", a.farm());
        mvc.perform(get(a.route()).header("Authorization", a.token())).andExpect(status().isOk()).andExpect(jsonPath("$.data").isEmpty());
    }

    @Test void rejectsSuspendedFarm() throws Exception {
        var a = actor();
        jdbc.update("UPDATE farms SET status='SUSPENDED' WHERE id=?", a.farm()); entities.clear();
        mvc.perform(get(a.route()).header("Authorization", a.token())).andExpect(status().isForbidden());
    }

    @Test void preservesExistingSubscriptionWhenPlanDisabled() throws Exception {
        var a = actor();
        jdbc.update("UPDATE service_plans SET status='DISABLED' WHERE code='DEFAULT'");
        mvc.perform(get(a.route()).header("Authorization", a.token()).header("X-Farm-Id", a.farm()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.planCode").value("DEFAULT"));
    }

    @Test void appliesInclusiveStartAndExclusiveExpiryWithoutMutatingRows() throws Exception {
        var a = actor();
        Instant start = Instant.parse("2026-01-01T00:00:00Z");
        Instant end = Instant.parse("2026-02-01T00:00:00Z");
        jdbc.update("UPDATE farm_subscriptions SET started_at=?,expires_at=? WHERE farm_id=?",
                Timestamp.from(start), Timestamp.from(end), a.farm());
        assertThat(subscriptions.findActive(a.farm(), start.minusSeconds(1))).isEmpty();
        assertThat(subscriptions.findActive(a.farm(), start)).isPresent();
        assertThat(subscriptions.findActive(a.farm(), end.minusSeconds(1))).isPresent();
        assertThat(subscriptions.findActive(a.farm(), end)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT status FROM farm_subscriptions WHERE farm_id=?", String.class, a.farm()))
                .isEqualTo("ACTIVE");
    }

    @Test void ignoresInactiveHistoryAndMapsPlanAndUtcDates() throws Exception {
        var a = actor(); var b = actor();
        UUID history = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO farm_subscriptions(id,farm_id,service_plan_id,status,started_at,auto_renew)
                VALUES(?,?,'00000000-0000-0000-0000-000000000001','EXPIRED','2099-01-01T00:00:00Z',false)
                """, history, a.farm());
        jdbc.update("UPDATE farm_subscriptions SET started_at='2020-01-01T00:00:00Z',expires_at='2090-01-01T00:00:00Z',auto_renew=true WHERE farm_id=? AND status='ACTIVE'", a.farm());
        String id = jdbc.queryForObject("SELECT id::text FROM farm_subscriptions WHERE farm_id=? AND status='ACTIVE'", String.class, a.farm());
        mvc.perform(get(a.route()).header("Authorization", a.token()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.id").value(id))
                .andExpect(jsonPath("$.data.planId").value("00000000-0000-0000-0000-000000000001"))
                .andExpect(jsonPath("$.data.planName").value("Default plan"))
                .andExpect(jsonPath("$.data.startedAt").value("2020-01-01T00:00:00Z"))
                .andExpect(jsonPath("$.data.expiresAt").value("2090-01-01T00:00:00Z"))
                .andExpect(jsonPath("$.data.autoRenew").value(true));
        // A different farm's active row must not fill a missing subscription.
        jdbc.update("UPDATE farm_subscriptions SET status='CANCELLED' WHERE farm_id=?", a.farm());
        mvc.perform(get(a.route()).header("Authorization", a.token())).andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty());
        assertThat(subscriptions.findActive(b.farm(), Instant.now())).isPresent();
    }
}
