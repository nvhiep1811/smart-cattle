package com.smartcattle.core_service.integration.sync;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.sync.cursor.SyncCursorService;
import jakarta.persistence.EntityManager;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.transaction.TestTransaction;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class SyncCursorAckIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;
    @Autowired UserRepository users;
    @Autowired SyncCursorService cursors;

    @AfterEach void clearAuthentication() { SecurityContextHolder.clearContext(); }

    private JsonNode owner() throws Exception {
        String name = "cursor_" + UUID.randomUUID().toString().replace("-", "");
        return json.readTree(mvc.perform(post("/test/farms")
                .with(r -> { r.setRemoteAddr(name); return r; })
                .contentType("application/json").content(json.writeValueAsString(Map.of(
                        "username", name, "email", name + "@example.test", "password", "StrongPass!123", "farmName", "Cursor test"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
    }

    private String farm(JsonNode user) { return user.path("user").path("memberships").get(0).path("farmId").asText(); }
    private String token(JsonNode user) { return "Bearer " + user.path("token").asText(); }
    private UUID register(JsonNode user) throws Exception {
        return UUID.fromString(json.readTree(mvc.perform(post("/sync/devices")
                .header("Authorization", token(user)).header("X-Farm-Id", farm(user))
                .with(r -> { r.setRemoteAddr(user.path("user").path("id").asText()); return r; })
                .contentType("application/json").content(json.writeValueAsString(Map.of(
                        "installationId", UUID.randomUUID(), "platform", "ANDROID", "appVersion", "1.0"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data").path("id").asText());
    }

    private void authenticate(JsonNode user) {
        var principal = users.findById(UUID.fromString(user.path("user").path("id").asText())).orElseThrow();
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of()));
    }

    private void position(JsonNode user, long sequence, long floor) {
        jdbc.update("""
                INSERT INTO sync_farm_counters(farm_id,last_sequence,retention_floor) VALUES (?,?,?)
                ON CONFLICT(farm_id) DO UPDATE SET last_sequence=EXCLUDED.last_sequence,retention_floor=EXCLUDED.retention_floor
                """, UUID.fromString(farm(user)), sequence, floor);
    }

    private SyncCursorService.IssuedCursor issue(JsonNode user, UUID device, long sequence) {
        authenticate(user);
        return cursors.issue(UUID.fromString(farm(user)), device, sequence);
    }

    private ResultActions ack(JsonNode user, UUID device, String cursor) throws Exception {
        return mvc.perform(post("/sync/ack").header("Authorization", token(user)).header("X-Farm-Id", farm(user))
                .with(r -> { r.setRemoteAddr(device.toString()); return r; })
                .contentType("application/json").content(json.writeValueAsString(Map.of("deviceId", device, "cursor", cursor))));
    }

    private void untouched(UUID device) {
        assertThat(jdbc.queryForObject("SELECT last_ack_sequence FROM sync_devices WHERE id=?", Long.class, device)).isZero();
        assertThat(jdbc.queryForObject("SELECT last_sync_at FROM sync_devices WHERE id=?", Instant.class, device)).isNull();
    }

    @Test void unknownCursorIsRejectedWithoutConfirmingSynchronization() throws Exception {
        var user = owner();
        UUID device = register(user);
        mvc.perform(post("/sync/ack").header("Authorization", token(user)).header("X-Farm-Id", farm(user))
                .contentType("application/json").content(json.writeValueAsString(Map.of("deviceId", device, "cursor", "A".repeat(43)))))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("SYNC_CURSOR_INVALID"));
        untouched(device);
    }

    @Test void issuanceStoresOnlyHashWithNonSlidingExpiryAndDoesNotAcknowledge() throws Exception {
        var user = owner(); var device = register(user);
        Instant before = Instant.now();
        var issued = issue(user, device, 0);
        var second = issue(user, device, 0);
        assertThat(issued.cursor()).matches("[A-Za-z0-9_-]{43}").isNotEqualTo(second.cursor());
        assertThat(issued.expiresAt()).isAfter(before.plusSeconds(29L * 86400)).isBefore(Instant.now().plusSeconds(31L * 86400));
        var hashes = jdbc.queryForList("SELECT token_hash FROM sync_cursors WHERE device_id=?", String.class, device);
        assertThat(hashes).hasSize(2).allSatisfy(hash -> assertThat(hash).matches("[0-9a-f]{64}").isNotEqualTo(issued.cursor()));
        untouched(device);
        ack(user, device, issued.cursor()).andExpect(status().isOk()).andExpect(jsonPath("$.data.acknowledgedSequence").value(0));
        assertThat(jdbc.queryForList("SELECT expires_at FROM sync_cursors WHERE device_id=?", Timestamp.class, device))
                .extracting(timestamp -> timestamp.toInstant()).contains(issued.expiresAt(), second.expiresAt());
    }

    @Test void ackAdvancesMonotonicallyAndAcceptsReplayOrLowerDeliveredCursor() throws Exception {
        var user = owner(); var device = register(user);
        position(user, 10, 0);
        var low = issue(user, device, 3); var high = issue(user, device, 8);
        untouched(device);
        for (String cursor : new String[]{high.cursor(), high.cursor(), low.cursor()}) {
            ack(user, device, cursor).andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.acknowledgedSequence").value(8))
                    .andExpect(jsonPath("$.data.lastSyncAt").isString());
        }
        assertThat(jdbc.queryForObject("SELECT last_ack_sequence FROM sync_devices WHERE id=?", Long.class, device)).isEqualTo(8);
        assertThat(jdbc.queryForObject("SELECT last_sync_at FROM sync_devices WHERE id=?", Timestamp.class, device)).isNotNull();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_change_logs WHERE farm_id=?", Integer.class, UUID.fromString(farm(user)))).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_push_receipts WHERE device_id=?", Integer.class, device)).isZero();
    }

    @Test void cursorCannotBeUsedOnAnotherDeviceEvenIfSameUserAndFarm() throws Exception {
        var user = owner(); var first = register(user); var second = register(user);
        String cursor = issue(user, first, 0).cursor();
        ack(user, second, cursor).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("SYNC_CURSOR_INVALID"));
        untouched(first); untouched(second);
    }

    @Test void cursorCannotBeUsedByAnotherUserInSameFarm() throws Exception {
        var owner = owner(); var worker = owner();
        jdbc.update("""
                INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status)
                VALUES (?,?,?,'FIELD_WORKER','ACTIVE')
                """, UUID.randomUUID(), UUID.fromString(farm(owner)), UUID.fromString(worker.at("/user/id").asText()));
        em.clear();
        // Select the new membership's farm for the test requests; the backend resolves the binding.
        var workerMembership = (ObjectNode) worker.path("user").path("memberships").get(0);
        workerMembership.put("farmId", farm(owner));
        var device = register(owner); var workerDevice = register(worker);
        var issued = issue(owner, device, 0);
        ack(worker, workerDevice, issued.cursor()).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("SYNC_CURSOR_INVALID"));
        ack(worker, device, issued.cursor()).andExpect(status().isForbidden());
        untouched(workerDevice); untouched(device);
    }

    @Test void cursorCannotCrossFarmBindingAndDoesNotDiscloseForeignExpiry() throws Exception {
        var first = owner(); var second = owner();
        var firstDevice = register(first); var secondDevice = register(second);
        var cursor = issue(first, firstDevice, 0);
        jdbc.update("UPDATE sync_cursors SET created_at=clock_timestamp()-interval '32 days',expires_at=clock_timestamp()-interval '1 day' WHERE device_id=?", firstDevice);
        ack(second, secondDevice, cursor.cursor()).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("SYNC_CURSOR_INVALID"));
        ack(second, firstDevice, cursor.cursor()).andExpect(status().isForbidden());
        untouched(secondDevice);
    }

    @ParameterizedTest @ValueSource(strings = {"scope", "role"})
    void changedScopeOrRoleRequiresBootstrap(String change) throws Exception {
        var user = owner(); var device = register(user); var issued = issue(user, device, 0);
        if (change.equals("scope")) jdbc.update("UPDATE farm_memberships SET sync_scope_version=sync_scope_version+1 WHERE farm_id=?", UUID.fromString(farm(user)));
        else jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER' WHERE farm_id=?", UUID.fromString(farm(user)));
        em.clear();
        ack(user, device, issued.cursor()).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SYNC_SCOPE_CHANGED"));
        untouched(device);
        ack(user, device, issue(user, device, 0).cursor()).andExpect(status().isOk());
    }

    @ParameterizedTest @ValueSource(strings = {"device", "membership", "farm", "admin"})
    void lostAccessIsForbiddenEvenWithPreviouslyIssuedCursor(String change) throws Exception {
        var user = owner(); var device = register(user); var issued = issue(user, device, 0);
        switch (change) {
            case "device" -> jdbc.update("UPDATE sync_devices SET status='REVOKED' WHERE id=?", device);
            case "membership" -> jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=?", UUID.fromString(farm(user)));
            case "farm" -> jdbc.update("UPDATE farms SET status='SUSPENDED' WHERE id=?", UUID.fromString(farm(user)));
            case "admin" -> jdbc.update("UPDATE users SET platform_role='SUPER_ADMIN' WHERE id=?", UUID.fromString(user.path("user").path("id").asText()));
        }
        em.clear();
        ack(user, device, issued.cursor()).andExpect(status().isForbidden());
        untouched(device);
    }

    @Test void disabledUserIsRejectedByLiveDatabaseCheckEvenWithStalePrincipal() throws Exception {
        var user = owner(); var device = register(user); var issued = issue(user, device, 0);
        authenticate(user);
        jdbc.update("UPDATE users SET enabled=false WHERE id=?", UUID.fromString(user.path("user").path("id").asText()));
        assertThatThrownBy(() -> cursors.resolve(UUID.fromString(farm(user)), device, issued.cursor()))
                .isInstanceOfSatisfying(AppException.class, ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        untouched(device);
    }

    @ParameterizedTest @ValueSource(strings = {"expiry", "protocol", "floor"})
    void expiredOrIncompatibleCursorRequiresBootstrap(String change) throws Exception {
        var user = owner(); var device = register(user); position(user, 5, 0);
        var issued = issue(user, device, 2);
        switch (change) {
            case "expiry" -> jdbc.update("UPDATE sync_cursors SET created_at=clock_timestamp()-interval '32 days',expires_at=clock_timestamp()-interval '1 day' WHERE device_id=?", device);
            case "protocol" -> jdbc.update("UPDATE sync_cursors SET protocol_version=2 WHERE device_id=?", device);
            case "floor" -> position(user, 5, 3);
        }
        ack(user, device, issued.cursor()).andExpect(status().isGone()).andExpect(jsonPath("$.code").value("SYNC_BOOTSTRAP_REQUIRED"));
        untouched(device);
    }

    @Test void cursorExactlyAtRetentionFloorIsStillValid() throws Exception {
        var user = owner(); var device = register(user); position(user, 5, 0);
        var issued = issue(user, device, 2); position(user, 5, 2);
        ack(user, device, issued.cursor()).andExpect(status().isOk()).andExpect(jsonPath("$.data.acknowledgedSequence").value(2));
    }

    @ParameterizedTest @ValueSource(longs = {-1, 6})
    void issuerRejectsNegativeOrFutureSequence(long sequence) throws Exception {
        var user = owner(); var device = register(user); position(user, 5, 0);
        assertThatThrownBy(() -> issue(user, device, sequence)).isInstanceOfSatisfying(AppException.class,
                ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.SYNC_CURSOR_INVALID));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_cursors WHERE device_id=?", Integer.class, device)).isZero();
        untouched(device);
    }

    @Test void tokenTamperingCannotJumpToUnissuedPosition() throws Exception {
        var user = owner(); var device = register(user); var issued = issue(user, device, 0);
        String altered = (issued.cursor().startsWith("A") ? "B" : "A") + issued.cursor().substring(1);
        for (String cursor : new String[]{altered, "99999", "x".repeat(129)}) {
            ack(user, device, cursor).andExpect(status().isBadRequest());
        }
        untouched(device);
    }

    @Test void cursorIssuanceRollsBackWithTheCallingTransaction() throws Exception {
        var user = owner(); var device = register(user); issue(user, device, 0);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_cursors WHERE device_id=?", Integer.class, device)).isEqualTo(1);
        TestTransaction.flagForRollback(); TestTransaction.end();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sync_cursors WHERE device_id=?", Integer.class, device)).isZero();
    }

    @Test void requestValidationAndAuthenticationAreRequired() throws Exception {
        var user = owner(); var device = register(user);
        for (String body : new String[]{"{}", "{\"deviceId\":\"" + device + "\",\"cursor\":\" \"}"}) {
            mvc.perform(post("/sync/ack").header("Authorization", token(user)).header("X-Farm-Id", farm(user))
                    .contentType("application/json").content(body)).andExpect(status().isBadRequest());
        }
        mvc.perform(post("/sync/ack").contentType("application/json")
                .content(json.writeValueAsString(Map.of("deviceId", device, "cursor", "A".repeat(43)))))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/sync/ack").header("Authorization", token(user)).contentType("application/json")
                .content(json.writeValueAsString(Map.of("deviceId", device, "cursor", "A".repeat(43)))))
                .andExpect(status().isBadRequest());
        untouched(device);
    }
}
