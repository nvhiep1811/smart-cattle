package com.smartcattle.core_service.domain.operations.work;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import com.smartcattle.core_service.domain.operations.work.WorkTask;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.SourceType;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.TimingState;
import java.time.Instant;
import java.lang.reflect.Modifier;
import java.time.LocalDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;

class WorkTaskJsonContractTest {
    private final ObjectMapper receipts = new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private final JsonMapper http = JsonMapper.builder().build();
    private static final UUID ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final LocalDateTime AT = LocalDateTime.of(2090, 1, 2, 10, 0);
    private static final Instant AUDIT = Instant.parse("2026-10-12T00:00:00Z");
    private static final String LEGACY_RECEIPT = """
            {"id":"00000000-0000-0000-0000-000000000001","farmId":null,
             "feedingScheduleId":null,"careScheduleId":null,"vaccinationScheduleId":null,
             "scheduledAt":"2090-01-02T10:00:00","assignedMembershipId":null,"status":"PLANNED",
             "createdBy":null,"createdAt":"2026-10-12T00:00:00Z","updatedAt":"2026-10-12T00:00:00Z",
             "sourceType":"STANDALONE","title":"Inspect","description":null,"dueAt":null,
             "priority":"NORMAL","progressPercent":0,"progressNote":null,"result":null,
             "cancellationReason":null,"startedAt":null,"completedAt":null,"version":7}
            """;

    @Test void legacyConstructorPreservesReceiptAndHttpShapeWithoutAbsentTimingFields() throws Exception {
        var task = new WorkTask(ID, null, null, null, null, AT, null, "PLANNED", null, AUDIT, AUDIT,
                SourceType.STANDALONE, "Inspect", null, null, Priority.NORMAL, 0, null, null, null, null, null, 7);
        assertThat(receipts.readTree(receipts.writeValueAsString(task))).isEqualTo(receipts.readTree(LEGACY_RECEIPT));
        assertThat(http.readTree(http.writeValueAsString(task))).isEqualTo(http.readTree(LEGACY_RECEIPT));
        assertThat(receipts.readValue(LEGACY_RECEIPT, WorkTask.class)).isEqualTo(task);
    }

    @Test void persistedLegacyReceiptIgnoresUnknownColumnsAndDefaultsNewTimingMetadata() throws Exception {
        var old = receipts.readTree(LEGACY_RECEIPT);
        ObjectNode withExtra = receipts.createObjectNode().setAll((ObjectNode) old);
        withExtra.put("futureColumn", "ignored");
        var task = receipts.treeToValue(withExtra, WorkTask.class);
        assertThat(task.title()).isEqualTo("Inspect");
        assertThat(task.version()).isEqualTo(7);
        assertThat(task.timeSlotId()).isNull();
        assertThat(task.timingState()).isNull();
        assertThat(task.timePlanVersion()).isNull();
        assertThat(task.deadlineOverdue()).isNull();
        assertThat(task.executionOverrun()).isNull();
        assertThat(task.evaluatedAt()).isNull();
        assertThat(http.readValue(withExtra.toString(), WorkTask.class)).isEqualTo(task);
    }

    @Test void fullTimingMetadataRoundTripsInReceiptAndHttpIncludingFalseFlags() throws Exception {
        var task = new WorkTask(ID, ID, ID, null, null, AT, ID, "IN_PROGRESS", ID, AUDIT, AUDIT,
                SourceType.FEEDING, "Inspect", "Details", AT.plusHours(2), Priority.HIGH, 25,
                "Started", null, null, AT, null, 9, ID, TimingState.RESERVED, AT, AT.plusHours(1),
                4L, ID, false, false, AT.plusMinutes(30));
        var receipt = receipts.writeValueAsString(task);
        assertThat(receipts.readValue(receipt, WorkTask.class)).isEqualTo(task);
        assertThat(http.readValue(http.writeValueAsString(task), WorkTask.class)).isEqualTo(task);
        assertThat(receipts.readTree(receipt).get("deadlineOverdue").booleanValue()).isFalse();
        assertThat(receipts.readTree(receipt).get("executionOverrun").booleanValue()).isFalse();
        assertThat(receipts.readTree(receipt).get("timePlanVersion").longValue()).isEqualTo(4);
        assertThat(receipts.readTree(receipt).get("plannedEndsAt").asText()).isEqualTo("2090-01-02T11:00:00");
        assertThat(receipts.readTree(receipt).size()).isEqualTo(32);
    }

    @Test void workTaskIsAnIndependentPublicDto() throws Exception {
        var dto = WorkTask.class;
        assertThat(dto.isRecord()).isTrue();
        assertThat(dto.getEnclosingClass()).isNull();
        assertThat(Modifier.isPublic(dto.getModifiers())).isTrue();
    }
}
