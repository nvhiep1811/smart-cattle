package com.smartcattle.core_service.integration.platform;

import com.smartcattle.core_service.testsupport.database.FreshPgActivity;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.domain.platform.farm.ChangeFarmStatusRequest;
import com.smartcattle.core_service.domain.platform.farm.PlatformFarmStatusService;
import java.sql.Connection;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;

@SpringBootTest
@AutoConfigureMockMvc
class PlatformFarmStatusRevocationIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void configuration(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;
    @Autowired PlatformFarmStatusService service;
    @Autowired MockMvc mvc;
    private User admin;
    private UUID farm;

    @BeforeEach void setup() {
        farm = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name,status) VALUES (?,?,'ACTIVE')", farm, "Revocation fixture");
        String name = "farm_revocation_" + UUID.randomUUID();
        admin = users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                .password("unused-fixture-hash").platformRole(PlatformRole.SUPER_ADMIN).build());
    }
    @AfterEach void clearSecurity() { SecurityContextHolder.clearContext(); }

    @ParameterizedTest @ValueSource(strings = {"DISABLED", "DEMOTED", "MISSING"})
    void stalePrincipalCannotAuthorizeStatusMutation(String change) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                admin, null, List.of(new SimpleGrantedAuthority("ROLE_SUPER_ADMIN"))));
        revoke(change);
        Throwable failure = catchThrowable(() -> service.change(farm,
                new ChangeFarmStatusRequest("SUSPENDED", 0L, "Fixture status change")));
        assertThat(failure).isInstanceOfSatisfying(AppException.class,
                denied -> assertThat(denied.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        assertUnchanged();
    }

    @ParameterizedTest @ValueSource(strings = {"DISABLED", "DEMOTED"})
    void revocationCommittedDuringObservedFarmWaitPreventsWrite(String change) throws Exception {
        String token = "Bearer " + tokens.generateToken(admin);
        try (Connection blocker = jdbc.getDataSource().getConnection(); var executor = Executors.newSingleThreadExecutor()) {
            blocker.setAutoCommit(false);
            try {
                int pid;
                try (var statement = blocker.createStatement(); var row = statement.executeQuery("SELECT pg_backend_pid()")) {
                    assertThat(row.next()).isTrue(); pid = row.getInt(1);
                }
                try (var statement = blocker.prepareStatement("SELECT id FROM farms WHERE id=? FOR UPDATE")) {
                    statement.setObject(1, farm);
                    try (var row = statement.executeQuery()) { assertThat(row.next()).isTrue(); }
                }
                var attempt = executor.submit(() -> mvc.perform(patch("/admin/farms/{id}/status", farm)
                        .header("Authorization", token).contentType("application/json")
                        .content("{\"status\":\"SUSPENDED\",\"expectedVersion\":0,\"reason\":\"Revocation race\"}"))
                        .andReturn().getResponse().getStatus());
                boolean waiting = false;
                long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
                while (System.nanoTime() < deadline) {
                    waiting = Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc,
                            "SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE ?=ANY(pg_blocking_pids(pid)))", Boolean.class, pid));
                    if (waiting) break;
                    Thread.sleep(20);
                }
                assertThat(waiting).as("authenticated request actually waits on the fixture farm lock").isTrue();
                revoke(change);
                blocker.commit();
                assertThat(attempt.get(15, TimeUnit.SECONDS)).isEqualTo(403);
            } finally { blocker.rollback(); }
        }
        assertUnchanged();
    }

    @ParameterizedTest @ValueSource(strings = {"DISABLED", "DEMOTED"})
    void authorizedCommandRetainsActorLockUntilCommit(String change) throws Exception {
        int key = farm.hashCode();
        jdbc.execute("""
                CREATE FUNCTION fixture_pause_farm_audit() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                  IF NEW.farm_id = '%s'::uuid THEN PERFORM pg_advisory_xact_lock(17760417, %d); END IF;
                  RETURN NEW;
                END $$
                """.formatted(farm, key));
        jdbc.execute("CREATE TRIGGER fixture_pause_farm_audit BEFORE INSERT ON farm_status_audit_logs "
                + "FOR EACH ROW EXECUTE FUNCTION fixture_pause_farm_audit()");
        String token = "Bearer " + tokens.generateToken(admin);
        try (Connection blocker = jdbc.getDataSource().getConnection(); var executor = Executors.newFixedThreadPool(2)) {
            blocker.setAutoCommit(false);
            try {
                int pid;
                try (var statement = blocker.createStatement(); var row = statement.executeQuery("SELECT pg_backend_pid()")) {
                    assertThat(row.next()).isTrue(); pid = row.getInt(1);
                }
                try (var statement = blocker.prepareStatement("SELECT pg_advisory_xact_lock(17760417, ?)")) {
                    statement.setInt(1, key); statement.execute();
                }
                var command = executor.submit(() -> mvc.perform(patch("/admin/farms/{id}/status", farm)
                        .header("Authorization", token).contentType("application/json")
                        .content("{\"status\":\"SUSPENDED\",\"expectedVersion\":0,\"reason\":\"Commit fence\"}"))
                        .andReturn().getResponse().getStatus());
                int commandPid = awaitBlockedBy(pid);
                var revocation = executor.submit(() -> revoke(change));
                awaitBlockedBy(commandPid);
                assertThat(revocation.isDone()).as("revocation cannot pass the command authority lock").isFalse();
                blocker.commit();
                assertThat(command.get(15, TimeUnit.SECONDS)).isEqualTo(200);
                revocation.get(15, TimeUnit.SECONDS);
            } finally { blocker.rollback(); }
        } finally {
            jdbc.execute("DROP TRIGGER fixture_pause_farm_audit ON farm_status_audit_logs");
            jdbc.execute("DROP FUNCTION fixture_pause_farm_audit()");
        }
        assertThat(jdbc.queryForMap("SELECT status,version FROM farms WHERE id=?", farm))
                .containsEntry("status", "SUSPENDED").containsEntry("version", 1L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_status_audit_logs WHERE farm_id=?", Integer.class, farm))
                .isEqualTo(1);
    }

    private int awaitBlockedBy(int blockerPid) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (System.nanoTime() < deadline) {
            List<Integer> waiting = FreshPgActivity.queryForList(jdbc,
                    "SELECT pid FROM pg_stat_activity WHERE ?=ANY(pg_blocking_pids(pid)) ORDER BY pid", Integer.class, blockerPid);
            if (!waiting.isEmpty()) return waiting.getFirst();
            Thread.sleep(20);
        }
        throw new AssertionError("No observed database waiter for fixture backend " + blockerPid);
    }

    private void revoke(String change) {
        int changed = switch (change) {
            case "DISABLED" -> jdbc.update("UPDATE users SET enabled=false,token_version=token_version+1 WHERE id=?", admin.getId());
            case "DEMOTED" -> jdbc.update("UPDATE users SET platform_role=NULL WHERE id=?", admin.getId());
            case "MISSING" -> jdbc.update("DELETE FROM users WHERE id=?", admin.getId());
            default -> throw new IllegalArgumentException("Unknown fixture revocation");
        };
        assertThat(changed).isEqualTo(1);
    }
    private void assertUnchanged() {
        assertThat(jdbc.queryForMap("SELECT status,version FROM farms WHERE id=?", farm))
                .containsEntry("status", "ACTIVE").containsEntry("version", 0L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_status_audit_logs WHERE farm_id=?", Integer.class, farm)).isZero();
    }
}
