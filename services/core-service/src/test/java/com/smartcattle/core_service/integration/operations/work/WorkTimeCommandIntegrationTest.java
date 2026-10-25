package com.smartcattle.core_service.integration.operations.work;

import com.smartcattle.core_service.integration.operations.work.WorkTaskTestSupport.Fixture;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.operations.work.WorkTask;
import com.smartcattle.core_service.domain.operations.work.WorkTaskRequestDecoder;
import com.smartcattle.core_service.domain.operations.work.WorkTimeConflictException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class WorkTimeCommandIntegrationTest extends WorkTaskTestSupport {
    @Autowired WorkTaskRequestDecoder decoder;
    @Autowired JsonMapper json;
    private Fixture owned;
    @Override Fixture fixture() { owned=super.fixture();return owned; }
    @AfterEach void cleanupCommittedFixture() {
        if(owned==null)return;
        new TransactionTemplate(transactions).executeWithoutResult(status->{
            jdbc.update("update work_tasks set time_slot_id=null,planned_starts_at=null,planned_ends_at=null,timing_state='UNSCHEDULED' where farm_id=?",owned.farm());
            jdbc.update("delete from work_time_slots where farm_id=?",owned.farm());
            jdbc.update("delete from work_time_plans where farm_id=?",owned.farm());
            jdbc.update("delete from work_execution_rounds where farm_id=?",owned.farm());
            cleanup(owned);
        });
    }

    private Map<String,Object> body(UUID member, String start, String end, String due) {
        return new HashMap<>(Map.of("title", "Inspect", "scheduledAt", start, "busyUntil", end,
                "dueAt", due, "priority", "NORMAL", "assignedMembershipId", member));
    }
    private WorkTask assign(Fixture f, Map<String,Object> body, String key) {
        return as(f.owner(), () -> lifecycle.create(f.farm(), key, decoder.create(json.valueToTree(body))));
    }
    private void firstAssignment(Fixture f) {
        assertThatCode(() -> assign(f, body(f.workerMember(), "2090-01-02T10:00", "2090-01-02T11:00", "2090-01-02T15:00"), UUID.randomUUID().toString()))
                .as("Explicit occupied interval must be accepted independently of the deadline").doesNotThrowAnyException();
    }
    @Test void standaloneCollisionRollsBackReceiptAuditAndTask() {
        var f = fixture(); firstAssignment(f);
        int receipts = count("cattle_command_receipts", f.farm()), audit = count("operations_audit_logs", f.farm());
        assertThatThrownBy(() -> assign(f, body(f.workerMember(), "2090-01-02T10:30", "2090-01-02T11:30", "2090-01-02T15:00"), UUID.randomUUID().toString()))
                .isInstanceOf(WorkTimeConflictException.class);
        assertThat(count("work_tasks", f.farm())).isEqualTo(1);
        assertThat(count("cattle_command_receipts", f.farm())).isEqualTo(receipts);
        assertThat(count("operations_audit_logs", f.farm())).isEqualTo(audit);
    }
    @Test void sameHourDifferentMemberAllowed() {
        var f = fixture(); firstAssignment(f);
        assertThatCode(() -> assign(f, body(f.ownerMember(), "2090-01-02T10:30", "2090-01-02T11:30", "2090-01-02T15:00"), UUID.randomUUID().toString()))
                .doesNotThrowAnyException();
        assertThat(count("work_time_slots", f.farm())).isEqualTo(2);
    }
    @Test void deadlineIsNotOccupiedIntervalAndAdjacentTaskIsAllowed() {
        var f = fixture(); firstAssignment(f);
        assertThatCode(() -> assign(f, body(f.workerMember(), "2090-01-02T11:00", "2090-01-02T12:00", "2090-01-02T11:15"), UUID.randomUUID().toString()))
                .doesNotThrowAnyException();
        assertThat(count("work_time_slots", f.farm())).isEqualTo(2);
        assertThat(jdbc.queryForObject("select max(planned_ends_at)::text from work_tasks where farm_id=?", String.class, f.farm()))
                .isEqualTo("2090-01-02 12:00:00");
    }
    @Test void missingBusyUntilCannotBeInferredFromDueAt() {
        var f = fixture(); var request = body(f.workerMember(), "2090-01-02T10:00", "2090-01-02T11:00", "2090-01-02T15:00");
        request.remove("busyUntil");
        assertThatThrownBy(() -> assign(f, request, UUID.randomUUID().toString()))
                .isInstanceOfSatisfying(AppException.class, exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
        assertThat(count("work_tasks", f.farm())).isZero();
    }
    @Test void authorizedReplayDoesNotReserveTwice() {
        var f = fixture(); var request = body(f.workerMember(), "2090-01-02T10:00", "2090-01-02T11:00", "2090-01-02T15:00");
        String key = UUID.randomUUID().toString();
        assertThatCode(() -> assign(f, request, key)).doesNotThrowAnyException();
        var result = assign(f, request, key);
        assertThat(assign(f, request, key)).isEqualTo(result);
        assertThat(count("work_time_slots", f.farm())).isEqualTo(1);
    }
    @Test void standaloneWindowKeepsExactSecondsInsteadOfRoundingToMinutes() {
        var f = fixture();
        assertThatCode(() -> assign(f, body(f.workerMember(), "2090-01-02T10:00:00.123456", "2090-01-02T10:00:45.123456", "2090-01-02T15:00"), UUID.randomUUID().toString()))
                .doesNotThrowAnyException();
        assertThat(jdbc.queryForObject("select extract(epoch from ends_at-starts_at) from work_time_slots where farm_id=?", String.class, f.farm()))
                .isEqualTo("45.000000");
    }
    private int count(String table, UUID farm) {
        return jdbc.queryForObject("select count(*) from " + table + " where farm_id=?", Integer.class, farm);
    }
}
