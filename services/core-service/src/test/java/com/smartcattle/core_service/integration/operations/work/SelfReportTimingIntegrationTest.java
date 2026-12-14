package com.smartcattle.core_service.integration.operations.work;

import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.SelfReportRequest;
import com.smartcattle.core_service.domain.operations.acceptance.SelfReportService;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.domain.operations.work.WorkTimeService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A worker's own report of work already done holds no time on the schedule: its time is behind it. Until it is handed
 * in (a by-cow type waits for its cows, the app may close half way) it must not leave the worker "unverified", which
 * refused every assignment to them for the day (409 WORK_TASK_TIME_UNVERIFIED) while the picker showed them free.
 */
@SpringBootTest
@Transactional
class SelfReportTimingIntegrationTest extends WorkTaskTestSupport {
    @Autowired SelfReportService selfReports;
    @Autowired WorkTimeService times;
    @Autowired OperationsClock clock;

    @Test void selfReportNotYetHandedInLeavesTheWorkerAssignable() {
        var f = fixture();
        var done = clock.now().minusMinutes(50).withNano(0);
        as(f.worker(), () -> selfReports.report(f.farm(), UUID.randomUUID().toString(),
                new SelfReportRequest("bath", "Tắm bò cả chuồng", null, done, 45, null, null)));
        var day = done.toLocalDate();

        assertThat(times.unknownSources(f.farm(), f.workerMember(), day, day)).isEmpty();
        assertThat(times.unknownSourcesForMembers(f.farm(), List.of(f.workerMember()), day, day)
                .get(f.workerMember())).isEmpty();
    }

    @Test void plannedWorkWithoutATimeStillLeavesTheWorkerUnverified() {
        var f = fixture();
        var at = clock.now().plusHours(2).withNano(0);
        jdbc.update("insert into work_tasks(id,farm_id,title,priority,status,scheduled_at,due_at,assigned_membership_id,created_by) values (?,?,'Legacy','NORMAL','PLANNED',?,?,?,?)",
                UUID.randomUUID(), f.farm(), at, at.plusHours(1), f.workerMember(), f.owner());
        var day = at.toLocalDate();

        assertThat(times.unknownSources(f.farm(), f.workerMember(), day, day)).hasSize(1);
        assertThat(times.unknownSourcesForMembers(f.farm(), List.of(f.workerMember()), day, day)
                .get(f.workerMember())).hasSize(1);
    }
}
