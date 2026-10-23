package com.smartcattle.core_service.integration.sync;

import java.sql.SQLException;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/** Schema contract first; each fixture is rolled back, including failing SQL. */
@SpringBootTest
class SyncChangeLogIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;

    private void inFixture(Consumer<UUID> assertion) {
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            tx.setRollbackOnly();
            UUID farm = UUID.randomUUID();
            jdbc.update("insert into farms(id,name) values (?,?)", farm, "journal_" + farm);
            assertion.accept(farm);
        });
    }

    private void insert(UUID farm, long sequence, String operation, String payload) {
        jdbc.update("""
                insert into sync_change_logs(farm_id,sequence,entity_type,entity_id,operation,payload)
                values (?,?,'CATTLE',?,?,?::jsonb)
                """, farm, sequence, UUID.randomUUID(), operation, payload);
    }

    private void sqlState(String expected, Runnable action) {
        Throwable failure = catchThrowable(action::run);
        assertThat(failure).isInstanceOf(DataIntegrityViolationException.class);
        Throwable root = failure;
        while (root.getCause() != null) root = root.getCause();
        assertThat(root).isInstanceOf(SQLException.class);
        assertThat(((SQLException) root).getSQLState()).isEqualTo(expected);
    }

    @Test void counterStartsAtZeroAndAcceptsObjectAndTombstone() {
        inFixture(farm -> {
            jdbc.update("insert into sync_farm_counters(farm_id) values (?)", farm);
            assertThat(jdbc.queryForObject("select last_sequence from sync_farm_counters where farm_id=?", Long.class, farm)).isZero();
            assertThat(jdbc.queryForObject("select retention_floor from sync_farm_counters where farm_id=?", Long.class, farm)).isZero();
            insert(farm, 1, "UPSERT", "{\"code\":\"C01\"}");
            insert(farm, 2, "DELETE", null);
            assertThat(jdbc.queryForObject("select count(*) from sync_change_logs where farm_id=?", Integer.class, farm)).isEqualTo(2);
        });
    }

    @Test void duplicateSequenceInSameFarmIsRejected() {
        inFixture(farm -> {
            insert(farm, 1, "DELETE", null);
            sqlState("23505", () -> insert(farm, 1, "DELETE", null));
        });
    }

    @Test void sequenceMustBePositive() {
        inFixture(farm -> sqlState("23514", () -> insert(farm, 0, "DELETE", null)));
    }

    @Test void tombstoneCannotContainOldPayload() {
        inFixture(farm -> sqlState("23514", () -> insert(farm, 1, "DELETE", "{\"code\":\"C01\"}")));
    }

    @Test void upsertRequiresObjectPayload() {
        for (String payload : new String[]{null, "null", "[]", "1"}) {
            inFixture(farm -> sqlState("23514", () -> insert(farm, 1, "UPSERT", payload)));
        }
    }

    @Test void missingFarmIsRejected() {
        inFixture(farm -> sqlState("23503", () -> insert(UUID.randomUUID(), 1, "DELETE", null)));
    }

    @Test void retentionFloorCannotExceedCounter() {
        inFixture(farm -> sqlState("23514", () -> jdbc.update(
                "insert into sync_farm_counters(farm_id,last_sequence,retention_floor) values (?,1,2)", farm)));
    }
}
