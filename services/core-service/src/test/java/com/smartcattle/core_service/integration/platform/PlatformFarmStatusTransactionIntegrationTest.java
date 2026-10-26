package com.smartcattle.core_service.integration.platform;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.domain.platform.farm.ChangeFarmStatusRequest;
import com.smartcattle.core_service.domain.platform.farm.PlatformFarmStatusService;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;

@SpringBootTest
@AutoConfigureMockMvc
class PlatformFarmStatusTransactionIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void configuration(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void dropSchema(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;
    @Autowired PlatformFarmStatusService service;
    private UUID farmId;
    private User admin;

    @BeforeEach void setup() {
        farmId = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name,status) VALUES (?,?,'ACTIVE')", farmId, "Transaction fixture");
        String name = "status_tx_" + UUID.randomUUID();
        admin = users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                .password("unused-test-hash").platformRole(PlatformRole.SUPER_ADMIN).build());
    }

    @AfterEach void cleanup() {
        SecurityContextHolder.clearContext();
        if (farmId != null) {
            jdbc.update("DELETE FROM farm_status_audit_logs WHERE farm_id=?", farmId);
            jdbc.update("DELETE FROM farms WHERE id=?", farmId);
        }
        if (admin != null) users.deleteById(admin.getId());
    }

    @Test void auditInsertFailureRollsBackStatusAndVersion() {
        // An isolated fixture constraint fails the audit INSERT after a valid actor's UPDATE.
        jdbc.execute("ALTER TABLE farm_status_audit_logs ADD CONSTRAINT fixture_reject_audit CHECK (false) NOT VALID");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                admin, null, List.of(new SimpleGrantedAuthority("ROLE_SUPER_ADMIN"))));
        Throwable failure;
        try {
            failure = catchThrowable(() -> service.change(farmId,
                    new ChangeFarmStatusRequest("SUSPENDED", 0L, "Rollback fixture")));
        } finally {
            jdbc.execute("ALTER TABLE farm_status_audit_logs DROP CONSTRAINT fixture_reject_audit");
        }
        assertThat(failure).isInstanceOf(DataIntegrityViolationException.class);
        Throwable root = failure;
        while (root.getCause() != null) root = root.getCause();
        assertThat(root).isInstanceOf(SQLException.class);
        assertThat(((SQLException) root).getSQLState()).isEqualTo("23514");
        assertThat(root.getMessage()).contains("fixture_reject_audit");
        assertThat(jdbc.queryForMap("SELECT status,version FROM farms WHERE id=?", farmId))
                .containsEntry("status", "ACTIVE").containsEntry("version", 0L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_status_audit_logs WHERE farm_id=?", Integer.class, farmId))
                .isZero();
    }

    @Test void concurrentAdminsWithSameVersionProduceOneChangeAndOneAudit() throws Exception {
        String token = "Bearer " + tokens.generateToken(admin);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> submit(token, ready, start));
            var second = executor.submit(() -> submit(token, ready, start));
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 409);
            assertThat(jdbc.queryForMap("SELECT status,version FROM farms WHERE id=?", farmId))
                    .containsEntry("status", "SUSPENDED").containsEntry("version", 1L);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_status_audit_logs WHERE farm_id=?", Integer.class, farmId))
                    .isEqualTo(1);
        } finally {
            start.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    private int submit(String token, CountDownLatch ready, CountDownLatch start) throws Exception {
        ready.countDown();
        if (!start.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Timed out waiting for test start");
        return mvc.perform(patch("/admin/farms/{id}/status", farmId).header("Authorization", token)
                .contentType("application/json")
                .content("{\"status\":\"SUSPENDED\",\"expectedVersion\":0,\"reason\":\"Concurrent test\"}"))
                .andReturn().getResponse().getStatus();
    }

    @Test
    @WithMockUser(roles = "FARM_OWNER")
    void serviceRejectsMemberWithoutController() {
        assertThatThrownBy(() -> service.change(farmId, new ChangeFarmStatusRequest("SUSPENDED", 0L, "Reason")))
                .isInstanceOf(AccessDeniedException.class);
    }
}
