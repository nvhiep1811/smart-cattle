package com.smartcattle.core_service.integration.operations.work;

import com.smartcattle.core_service.integration.operations.work.WorkTaskTestSupport.Fixture;

import com.smartcattle.core_service.domain.operations.work.WorkTimeService;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.TimingRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.SourceRef;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.SourceType;
import com.smartcattle.core_service.domain.operations.work.WorkTaskRequestDecoder;
import com.smartcattle.core_service.domain.operations.work.WorkTask;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

@SpringBootTest
@Transactional
class WorkTimePlanMetadataIntegrationTest extends WorkTaskTestSupport {
    @Autowired WorkTimeService times;
    @Autowired WorkTaskRequestDecoder decoder;
    @Autowired JsonMapper json;
    private WorkTask assigned(Fixture f) {
        return as(f.owner(),()->lifecycle.create(f.farm(),UUID.randomUUID().toString(),decoder.create(json.valueToTree(Map.of(
                "title","Fixture","scheduledAt","2090-01-01T10:00","busyUntil","2090-01-01T11:00","dueAt","2090-01-01T12:00","priority","NORMAL","assignedMembershipId",f.workerMember())))));
    }
    @Test void creationExposesCapturedTimePlanVersion() {
        var f=fixture();assertThat(assigned(f).timePlanVersion()).isEqualTo(1);
    }
    @Test void newRepairOfSameIntervalHasTruthfulVersionInsteadOfNoChangesFailure() {
        var f=fixture();var task=assigned(f);
        assertThatCode(()->as(f.owner(),()->times.repairTiming(f.farm(),new SourceRef(SourceType.STANDALONE,task.id()),UUID.randomUUID().toString(),
                new TimingRequest(1L,null,LocalDateTime.parse("2090-01-01T11:00"),null,null)))).doesNotThrowAnyException();
        assertThat(jdbc.queryForObject("select time_plan_version from work_tasks where id=?",Long.class,task.id())).isEqualTo(2);
    }
}
