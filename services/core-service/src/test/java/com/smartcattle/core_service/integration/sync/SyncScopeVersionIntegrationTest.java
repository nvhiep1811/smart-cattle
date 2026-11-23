package com.smartcattle.core_service.integration.sync;

import com.smartcattle.core_service.domain.sync.scope.SyncScopeVersionService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = {
        "app.r2.endpoint=",
        "app.r2.access-key=",
        "app.r2.secret-key=",
        "app.r2.bucket="
})
class SyncScopeVersionIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired SyncScopeVersionService scopes;

    @Test
    void scopeVersionStartsAtZeroAndIncrementsOnlyWhenTouched() {
        fixture((farm, worker, otherFarmMembership) -> {
            assertThat(version(worker)).isZero();

            inTransaction(() -> scopes.touch(farm, worker));
            inTransaction(() -> scopes.touch(farm, worker));

            assertThat(version(worker)).isEqualTo(2L);
            assertThat(version(otherFarmMembership)).isZero();
        });
    }

    @Test
    void membershipFromAnotherFarmCannotBeTouched() {
        fixture((farm, worker, otherFarmMembership) -> assertThatThrownBy(
                () -> inTransaction(() -> scopes.touch(farm, otherFarmMembership)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Sync scope membership does not belong to farm"));
    }

    @Test
    void failedTransactionRollsBackScopeVersion() {
        fixture((farm, worker, ignored) -> {
            assertThatThrownBy(() -> inTransaction(() -> {
                scopes.touch(farm, worker);
                throw new IllegalStateException("rollback");
            })).isInstanceOf(IllegalStateException.class);

            assertThat(version(worker)).isZero();
        });
    }

    private long version(UUID membership) {
        return jdbc.queryForObject("select sync_scope_version from farm_memberships where id=?", Long.class, membership);
    }

    private void inTransaction(Runnable action) {
        new TransactionTemplate(transactions).executeWithoutResult(status -> action.run());
    }

    private void fixture(FixtureCheck check) {
        UUID farm = UUID.randomUUID();
        UUID otherFarm = UUID.randomUUID();
        UUID owner = UUID.randomUUID();
        UUID worker = UUID.randomUUID();
        UUID otherWorker = UUID.randomUUID();
        UUID membership = UUID.randomUUID();
        UUID otherFarmMembership = UUID.randomUUID();
        jdbc.update("insert into users(id,username,email,password) values (?,?,?,?)", owner, "scope_owner_" + owner, owner + "@test.local", "x");
        jdbc.update("insert into users(id,username,email,password) values (?,?,?,?)", worker, "scope_worker_" + worker, worker + "@test.local", "x");
        jdbc.update("insert into users(id,username,email,password) values (?,?,?,?)", otherWorker, "scope_other_" + otherWorker, otherWorker + "@test.local", "x");
        jdbc.update("insert into farms(id,name) values (?,?)", farm, "scope_farm_" + farm);
        jdbc.update("insert into farms(id,name) values (?,?)", otherFarm, "scope_other_farm_" + otherFarm);
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role) values (?,? ,?,'FARM_OWNER')", UUID.randomUUID(), farm, owner);
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role) values (?,? ,?,'FIELD_WORKER')", membership, farm, worker);
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role) values (?,? ,?,'FIELD_WORKER')", otherFarmMembership, otherFarm, otherWorker);
        try {
            check.run(farm, membership, otherFarmMembership);
        } finally {
            jdbc.update("delete from farm_memberships where farm_id in (?,?)", farm, otherFarm);
            jdbc.update("delete from farms where id in (?,?)", farm, otherFarm);
            jdbc.update("delete from users where id in (?,?,?)", owner, worker, otherWorker);
        }
    }

    @FunctionalInterface
    private interface FixtureCheck {
        void run(UUID farm, UUID worker, UUID otherFarmMembership);
    }
}
