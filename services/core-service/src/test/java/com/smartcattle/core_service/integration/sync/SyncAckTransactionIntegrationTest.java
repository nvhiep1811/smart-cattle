package com.smartcattle.core_service.integration.sync;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.domain.sync.ack.SyncAckDtos;
import com.smartcattle.core_service.domain.sync.ack.SyncAckService;
import com.smartcattle.core_service.domain.sync.cursor.SyncCursorService;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Intentionally no test transaction: HTTP must create and commit its own transaction. */
@SpringBootTest
@AutoConfigureMockMvc
class SyncAckTransactionIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;
    @Autowired ObjectMapper json;
    @Autowired SyncCursorService cursors;
    @Autowired SyncAckService acknowledgements;
    @Autowired PlatformTransactionManager transactions;

    private User user;
    private UUID farm;
    private UUID device;
    private String bearer;

    @BeforeEach void setup() {
        String name = "ack_tx_" + UUID.randomUUID().toString().replace("-", "");
        user = users.save(User.builder().username(name).email(name + "@example.test").password("unused").build());
        bearer = "Bearer " + tokens.generateToken(user);
        farm = UUID.randomUUID(); device = UUID.randomUUID(); UUID membership = UUID.randomUUID();
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.update("INSERT INTO farms(id,name) VALUES (?,?)", farm, name);
            jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')", membership, farm, user.getId());
            jdbc.update("INSERT INTO sync_devices(id,user_id,farm_membership_id,installation_id,platform,app_version) VALUES (?,?,?,?,'ANDROID','1.0')",
                    device, user.getId(), membership, UUID.randomUUID());
            jdbc.update("INSERT INTO sync_farm_counters(farm_id,last_sequence) VALUES (?,10)", farm);
        });
    }

    @AfterEach void cleanup() {
        SecurityContextHolder.clearContext();
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            // Only this test's committed fixture. Cursor rows cascade from the owned device.
            if (device != null) jdbc.update("DELETE FROM sync_devices WHERE id=?", device);
            if (farm != null) {
                jdbc.update("DELETE FROM sync_farm_counters WHERE farm_id=?", farm);
                jdbc.update("DELETE FROM farm_memberships WHERE farm_id=?", farm);
                jdbc.update("DELETE FROM farms WHERE id=?", farm);
            }
            if (user != null) users.deleteById(user.getId());
        });
    }

    private <T> T withContext(Supplier<T> action) {
        var previousRequest = RequestContextHolder.getRequestAttributes();
        var previousSecurity = SecurityContextHolder.getContext();
        var request = new ServletRequestAttributes(new MockHttpServletRequest());
        var security = SecurityContextHolder.createEmptyContext();
        security.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user, null, List.of()));
        RequestContextHolder.setRequestAttributes(request);
        SecurityContextHolder.setContext(security);
        try { return action.get(); }
        finally {
            request.requestCompleted();
            RequestContextHolder.setRequestAttributes(previousRequest);
            SecurityContextHolder.setContext(previousSecurity);
        }
    }

    private String issue(long sequence) {
        return withContext(() -> new TransactionTemplate(transactions)
                .execute(status -> cursors.issue(farm, device, sequence).cursor()));
    }

    private ResultActions ack(String cursor) throws Exception {
        return mvc.perform(post("/sync/ack").header("Authorization", bearer).header("X-Farm-Id", farm)
                .with(r -> { r.setRemoteAddr(device.toString()); return r; })
                .contentType("application/json").content(json.writeValueAsString(Map.of("deviceId", device, "cursor", cursor))));
    }

    private long committedSequence() {
        return jdbc.queryForObject("SELECT last_ack_sequence FROM sync_devices WHERE id=?", Long.class, device);
    }

    @Test void httpAckCreatesAndCommitsItsOwnTransaction() throws Exception {
        ack(issue(8)).andExpect(status().isOk()).andExpect(jsonPath("$.data.acknowledgedSequence").value(8));
        assertThat(committedSequence()).isEqualTo(8);
        assertThat(jdbc.queryForObject("SELECT last_sync_at FROM sync_devices WHERE id=?", Timestamp.class, device)).isNotNull();
    }

    @Test void simultaneousHttpAcksKeepTheHighestCommittedSequence() throws Exception {
        String high = issue(8); String low = issue(3);
        var ready = new CountDownLatch(2); var start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var highAck = executor.submit(() -> {
                ready.countDown(); assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
                return ack(high).andExpect(status().isOk()).andReturn();
            });
            var lowAck = executor.submit(() -> {
                ready.countDown(); assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
                return ack(low).andExpect(status().isOk()).andReturn();
            });
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue(); start.countDown();
            highAck.get(30, TimeUnit.SECONDS); lowAck.get(30, TimeUnit.SECONDS);
            assertThat(committedSequence()).isEqualTo(8);
            ack(low).andExpect(status().isOk()).andExpect(jsonPath("$.data.acknowledgedSequence").value(8));
        } finally {
            start.countDown(); executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test void rollbackAfterAckRestoresSequenceAndLastSyncAt() {
        String cursor = issue(8);
        assertThatThrownBy(() -> withContext(() -> new TransactionTemplate(transactions).execute(status -> {
            assertThat(acknowledgements.ack(farm, new SyncAckDtos.Request(device, cursor)).acknowledgedSequence()).isEqualTo(8);
            throw new IllegalStateException("test rollback after ACK");
        }))).isInstanceOf(IllegalStateException.class).hasMessage("test rollback after ACK");
        assertThat(committedSequence()).isZero();
        assertThat(jdbc.queryForObject("SELECT last_sync_at FROM sync_devices WHERE id=?", Timestamp.class, device)).isNull();
    }
}
