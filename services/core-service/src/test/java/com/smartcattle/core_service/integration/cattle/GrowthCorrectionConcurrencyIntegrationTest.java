package com.smartcattle.core_service.integration.cattle;

import com.smartcattle.core_service.testsupport.database.FreshPgActivity;
import com.smartcattle.core_service.integration.cattle.GrowthCorrectionTestFixture.Actor;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;

@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class GrowthCorrectionConcurrencyIntegrationTest extends GrowthCorrectionTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();

    @DynamicPropertySource
    static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }

    @AfterAll
    static void dropOwnedSchema(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    private int raw(Actor a, UUID cow, UUID id, String key, Map<String,Object> body) throws Exception {
        return mvc.perform(as(patch(route(cow,id)),a).header("Idempotency-Key",key).contentType("application/json")
                .content(json.writeValueAsString(body))).andReturn().getResponse().getStatus();
    }
    @Test void onlyOneCorrectionWinsAtSameVersion() throws Exception {
        Actor a=owner(); UUID cow=cattle(a), id=growth(a,cow,"2026-01-11T09:00:00",220);
        int events=count("sync_change_logs",a.farm());
        try(var executor=Executors.newFixedThreadPool(2)) {
            var gate=new CountDownLatch(1);
            var first=executor.submit(()->{gate.await(); return raw(a,cow,id,"one",correction("2026-01-11T09:00:00",230,0));});
            var second=executor.submit(()->{gate.await(); return raw(a,cow,id,"two",correction("2026-01-11T09:00:00",240,0));});
            gate.countDown();
            assertThat(List.of(first.get(15,TimeUnit.SECONDS),second.get(15,TimeUnit.SECONDS))).containsExactlyInAnyOrder(200,409);
        }
        assertThat(jdbc.queryForObject("select version from growth_records where id=?",Long.class,id)).isEqualTo(1);
        assertThat(count("growth_record_corrections",a.farm())).isEqualTo(1);
        assertThat(count("sync_change_logs",a.farm())).isEqualTo(events+1);
    }
    @Test void rechecksCurrentRoleAfterWaitingBeforeReturningReceipt() throws Exception {
        Actor a=owner(), worker=worker(a); UUID cow=cattle(a), id=growth(worker,cow,"2026-01-11T09:00:00",220);
        var body=correction("2026-01-11T09:00:00",230,0);
        correct(a,cow,id,"receipt",body,200);
        assertAfterWaiting(a,cow,id,"receipt",body,
                "update farm_memberships set farm_role='FIELD_WORKER' where farm_id=? and user_id=?",403,a.farm(),a.user());
        assertThat(count("growth_record_corrections",a.farm())).isEqualTo(1);
    }
    @Test void userMembershipAndFarmRevocationBlockWaitingCorrections() throws Exception {
        for(String sql:List.of("update users set enabled=false where id=?",
                "update farm_memberships set status='DISABLED' where user_id=?",
                "update farms set status='SUSPENDED' where id=?")) {
            Actor a=owner(); UUID cow=cattle(a), id=growth(a,cow,"2026-01-11T09:00:00",220);
            Object target=sql.contains("update farms")?a.farm():a.user();
            assertAfterWaiting(a,cow,id,"denied",correction("2026-01-11T09:00:00",230,0),sql,403,target);
            assertThat(count("growth_record_corrections",a.farm())).isZero();
        }
    }
    @Test void soldOrExitedTransitionWinningFarmLockBlocksNewCorrection() throws Exception {
        for(String status:List.of("SOLD","EXITED")) {
            Actor a=owner(); UUID cow=cattle(a), id=growth(a,cow,"2026-01-11T09:00:00",220);
            assertAfterWaiting(a,cow,id,status,correction("2026-01-11T09:00:00",230,0),
                    "update cattle set status=? where id=?",409,status,cow);
            assertThat(count("growth_record_corrections",a.farm())).isZero();
        }
    }
    private void assertAfterWaiting(Actor a, UUID cow, UUID id, String key, Map<String,Object> body,
            String mutation, int expected, Object... args) throws Exception {
        try(var connection=Objects.requireNonNull(jdbc.getDataSource()).getConnection(); var executor=Executors.newSingleThreadExecutor()) {
            connection.setAutoCommit(false);
            try(var statement=connection.prepareStatement("select id from farms where id=? for update")) {
                statement.setObject(1,a.farm()); statement.executeQuery().close();
            }
            var submitted=new CountDownLatch(1);
            var future=executor.submit(()->{submitted.countDown(); return raw(a,cow,id,key,body);});
            try {
                assertThat(submitted.await(5,TimeUnit.SECONDS)).isTrue();
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
                boolean blocked=false;
                while(System.nanoTime()<deadline) {
                    blocked=Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc, """
                            select exists(select 1 from pg_stat_activity where datname=current_database()
                            and wait_event_type='Lock' and query like 'SELECT id FROM farms WHERE id=%FOR UPDATE%')
                            """,Boolean.class));
                    if(blocked) break;
                }
                assertThat(blocked).as("correction waited for farm lock after initial authorization").isTrue();
                try(var statement=connection.prepareStatement(mutation)) {
                    for(int i=0;i<args.length;i++) statement.setObject(i+1,args[i]);
                    statement.executeUpdate();
                }
                connection.commit();
                assertThat(future.get(10,TimeUnit.SECONDS)).isEqualTo(expected);
            } finally { connection.rollback(); }
        }
    }
    @Test void auditOrFeedFailureRollsBackAndSameKeyCanRetry() throws Exception {
        String schema = currentFixtureSchema();
        for(String table:List.of("cattle_audit_logs","sync_change_logs")) {
            Actor a=owner(); UUID cow=cattle(a),id=growth(a,cow,"2026-01-11T09:00:00",220);
            int events=count("sync_change_logs",a.farm());
            String constraint="gc_failure_"+UUID.randomUUID().toString().replace("-","");
            // Test-only, fixture-scoped failure at a real DB sink; never alter application databases.
            jdbc.execute("alter table "+schema+"."+table+" add constraint "+constraint+
                    " check (farm_id <> '"+a.farm()+"'::uuid) not valid");
            try { correct(a,cow,id,"retry",correction("2026-01-11T09:00:00",230,0),409); }
            finally { jdbc.execute("alter table "+schema+"."+table+" drop constraint "+constraint); }
            assertThat(jdbc.queryForObject("select version from growth_records where id=?",Long.class,id)).isZero();
            assertThat(jdbc.queryForObject("select weight_kg from growth_records where id=?",String.class,id)).isEqualTo("220.000");
            assertThat(count("growth_record_corrections",a.farm())).isZero();
            assertThat(count("sync_change_logs",a.farm())).isEqualTo(events);
            assertThat(jdbc.queryForObject("select count(*) from cattle_command_receipts where farm_id=? and method='PATCH'",Integer.class,a.farm())).isZero();
            correct(a,cow,id,"retry",correction("2026-01-11T09:00:00",230,0),200);
        }
    }
}
