package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.testsupport.database.FreshPgActivity;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.auth.api.AuthenticationOrigin;
import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.domain.platform.account.ChangeAccountStatusRequest;
import com.smartcattle.core_service.domain.platform.account.PlatformAccountService;
import com.smartcattle.core_service.domain.subscription.dto.ChangeServicePlanStatusRequest;
import com.smartcattle.core_service.domain.subscription.dto.CreateServicePlanRequest;
import com.smartcattle.core_service.domain.subscription.dto.UpdateServicePlanRequest;
import com.smartcattle.core_service.domain.subscription.dto.PlanFormulaRequests;
import com.smartcattle.core_service.domain.subscription.service.ServicePlanAdminService;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/** F03: current authority after the plan lock, retained through commit; no new production APIs required by tests. */
@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ServicePlanAuthorityRevocationIntegrationTest {
    enum Command { CREATE, UPDATE_DRAFT, STATUS, FORMULA }
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    private static final String FORMULA_UPDATE = """
            {"expectedRevision":0,"formula":{"baseFeeVnd":490000,"perCowVnd":15000,"freeCows":0,
             "staffBase":3,"staffPerStep":1,"farms":3,"scanOn":true,"scanBase":0,"scanPerCow":1.5,
             "botOn":true,"botBase":0,"botPerCow":1,"fcrReport":true,"lotProfit":true,"stepCows":50}}
            """;

    @DynamicPropertySource static void ownedSchema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper json;
    @Autowired ServicePlanAdminService catalog;
    @Autowired PlatformAccountService accounts;
    @Autowired PlatformTransactionManager transactions;

    @ParameterizedTest @EnumSource(value = Command.class, names = "CREATE", mode = EnumSource.Mode.EXCLUDE)
    void roleRevokedWhileHttpMutationWaitsForPlanLockPreventsAllWrites(Command command) throws Exception {
        assertRevocationWins(command, false);
    }

    @ParameterizedTest @EnumSource(value = Command.class, names = "CREATE", mode = EnumSource.Mode.EXCLUDE)
    void adminDisabledWhileHttpMutationWaitsForPlanLockPreventsAllWrites(Command command) throws Exception {
        assertRevocationWins(command, true);
    }

    @ParameterizedTest @EnumSource(Command.class)
    void admittedMutationRetainsAuthorityUntilCommitAgainstRealAdminDisable(Command command) throws Exception {
        User actor = admin(), revoker = admin();
        UUID plan = plan(command);
        AtomicReference<Future<?>> disable = new AtomicReference<>();
        try (var executor = Executors.newSingleThreadExecutor()) {
            new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                int blocker = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                authenticated(actor, () -> mutate(command, plan));
                disable.set(executor.submit(() -> authenticated(revoker,
                        () -> accounts.changeStatus(actor.getId(), new ChangeAccountStatusRequest(false, 0, "F03 regression")))));
                awaitLock(blocker, disable.get(), false);
                assertThat(jdbc.queryForObject("SELECT enabled FROM users WHERE id=?", Boolean.class, actor.getId())).isTrue();
            });
            disable.get().get(20, TimeUnit.SECONDS);
        }
        assertThat(jdbc.queryForObject("SELECT enabled FROM users WHERE id=?", Boolean.class, actor.getId())).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM service_plan_audit_logs WHERE actor_id=?",
                Integer.class, actor.getId())).isEqualTo(1);
    }

    @ParameterizedTest @EnumSource(Command.class)
    void activeAdministratorHttpMutationCommitsOneAuditWithoutOuterTransaction(Command command) throws Exception {
        User actor = admin();
        UUID plan = plan(command);
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();

        int response = http(command, plan, actor);

        assertThat(response).isEqualTo(command == Command.CREATE ? 201 : 200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM service_plan_audit_logs WHERE actor_id=?",
                Integer.class, actor.getId())).isEqualTo(1);
        if (command == Command.FORMULA) {
            assertThat(jdbc.queryForObject("SELECT formula_revision FROM service_plans WHERE id=?", Long.class, plan)).isEqualTo(1L);
        } else if (command != Command.CREATE) {
            assertThat(jdbc.queryForObject("SELECT version FROM service_plans WHERE id=?", Long.class, plan)).isEqualTo(1L);
        }
    }

    private void assertRevocationWins(Command command, boolean disableAccount) throws Exception {
        User actor = admin(), revoker = admin();
        UUID plan = plan(command);
        var before = jdbc.queryForMap("SELECT * FROM service_plans WHERE id=?", plan);
        AtomicReference<Future<Integer>> response = new AtomicReference<>();
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
        try (var executor = Executors.newSingleThreadExecutor()) {
            new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                int blocker = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                jdbc.queryForObject("SELECT id FROM service_plans WHERE id=? FOR UPDATE", UUID.class, plan);
                response.set(executor.submit(() -> http(command, plan, actor)));
                awaitLock(blocker, response.get(), true);
                if (disableAccount) {
                    authenticated(revoker, () -> accounts.changeStatus(actor.getId(),
                            new ChangeAccountStatusRequest(false, 0, "F03 revoke while waiting")));
                } else {
                    jdbc.update("UPDATE users SET platform_role=NULL WHERE id=?", actor.getId());
                }
            });
            int result = response.get().get(20, TimeUnit.SECONDS);
            if (disableAccount) assertThat(result).isIn(401, 403);
            else assertThat(result).isEqualTo(403);
        }
        assertThat(jdbc.queryForMap("SELECT * FROM service_plans WHERE id=?", plan)).isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM service_plan_audit_logs WHERE plan_id=?",
                Integer.class, plan)).isZero();
    }

    private int http(Command command, UUID plan, User actor) throws Exception {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
        String path = "/admin/service-plans/" + plan;
        MockHttpServletRequestBuilder request = switch (command) {
            case CREATE -> post("/admin/service-plans").content(configuration(plan));
            case UPDATE_DRAFT -> put(path).content("{\"expectedVersion\":0,\"configuration\":" + configuration(plan) + "}");
            case STATUS -> patch(path + "/status").content("{\"expectedVersion\":0,\"status\":\"DISABLED\"}");
            case FORMULA -> put(path + "/formula").content(FORMULA_UPDATE);
        };
        return mvc.perform(request.header("Authorization", "Bearer " + jwt.generateToken(actor))
                .contentType("application/json")).andReturn().getResponse().getStatus();
    }

    private Object mutate(Command command, UUID plan) throws Exception {
        return switch (command) {
            case CREATE -> catalog.createDraft(json.readValue(configuration(plan), CreateServicePlanRequest.class));
            case UPDATE_DRAFT -> catalog.update(plan, new UpdateServicePlanRequest(0L,
                    json.readValue(configuration(plan), CreateServicePlanRequest.class)));
            case STATUS -> catalog.changeStatus(plan, new ChangeServicePlanStatusRequest(0L, "DISABLED"));
            case FORMULA -> catalog.updateFormula(plan, json.readValue(FORMULA_UPDATE, PlanFormulaRequests.Update.class));
        };
    }

    private UUID plan(Command command) {
        UUID id = UUID.randomUUID();
        if (command != Command.CREATE) {
            jdbc.update("""
                    INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status)
                    VALUES (?,?,'F03 before',120000,'VND',1,?)
                    """, id, code(id), command == Command.STATUS ? "ACTIVE" : "DISABLED");
        }
        return id;
    }

    private String configuration(UUID id) {
        return "{\"code\":\"" + code(id) + "\",\"name\":\"F03 after\"}";
    }

    private String code(UUID id) { return "F03_" + id.toString().replace("-", "").toUpperCase(Locale.ROOT); }

    private User admin() {
        String name = "f03_" + UUID.randomUUID().toString().replace("-", "");
        return users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                .password("unused-test-hash").platformRole(PlatformRole.SUPER_ADMIN).build());
    }

    private <T> T authenticated(User actor, Callable<T> action) {
        var previous = SecurityContextHolder.getContext();
        var context = SecurityContextHolder.createEmptyContext();
        var authentication = new UsernamePasswordAuthenticationToken(actor, null,
                List.of(new SimpleGrantedAuthority("ROLE_SUPER_ADMIN")));
        authentication.setDetails(new AuthenticationOrigin(actor.getId(), actor.getTokenVersion(), 0));
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        try { return action.call(); }
        catch (RuntimeException failure) { throw failure; }
        catch (Exception failure) { throw new IllegalStateException(failure); }
        finally { SecurityContextHolder.setContext(previous); }
    }

    private void awaitLock(int blocker, Future<?> work, boolean planLock) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        while (System.nanoTime() < deadline && !work.isDone()) {
            boolean waiting = Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc, """
                    SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE datname=current_database()
                        AND wait_event_type='Lock' AND ?=ANY(pg_blocking_pids(pid))
                        AND (?=false OR query ILIKE '%service_plans%'))
                    """, Boolean.class, blocker, planLock));
            if (waiting) return;
            try { Thread.sleep(20); }
            catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(interrupted);
            }
        }
        throw new AssertionError(planLock ? "HTTP mutation must actually wait for the plan lock"
                : "Administrator disable must wait until the admitted mutation commits");
    }
}
