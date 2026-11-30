package com.smartcattle.core_service.integration.sync;

import com.smartcattle.core_service.domain.operations.care.CareDtos.CareRecord;
import com.smartcattle.core_service.domain.operations.care.CareDtos.CareSchedule;
import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.FeedLog;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.FeedStatus;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.FeedSchedule;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.Frequency;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.ScheduleStatus;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.FeedType;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.TargetScope;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.TargetStatus;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.VaccinationRecord;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.VaccinationSchedule;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.VaccinationTarget;
import com.smartcattle.core_service.domain.operations.work.WorkTask;
import com.smartcattle.core_service.domain.sync.journal.SyncOperationProjectionMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class SyncOperationProjectionSerializationIntegrationTest {
    @Autowired JsonMapper json;
    @Autowired SyncOperationProjectionMapper mapper;

    private final UUID id = UUID.randomUUID();
    private final UUID farm = UUID.randomUUID();
    private final UUID other = UUID.randomUUID();
    private final Instant audit = Instant.parse("2026-09-21T00:00:00Z");

    private JsonNode wire(Object projection) {
        return json.readTree(json.writeValueAsString(projection));
    }

    private Set<String> names(JsonNode node) {
        Set<String> result = new HashSet<>();
        node.properties().forEach(entry -> result.add(entry.getKey()));
        return result;
    }

    @Test void feedTypeProjectionExcludesReferencePrice() {
        var node = wire(mapper.feedType(new FeedType(id, farm, "Hay", "kg", BigDecimal.ONE,
                new BigDecimal("9876543210.123456789"), FeedStatus.ACTIVE, audit, audit)));
        assertThat(names(node)).isEqualTo(Set.of("id", "farmId", "name", "unit", "kgPerUnit",
                "status", "createdAt", "updatedAt"));
        assertThat(node.toString()).doesNotContain("9876543210.123456789", "referencePrice");
    }

    @Test void feedingScheduleProjectionPreservesAssignmentAndNullableScope() {
        var node = wire(mapper.feedingSchedule(new FeedSchedule(id, farm, null, other, other,
                new BigDecimal("12.50"), LocalTime.of(8, 30), LocalDate.of(2026, 9, 21), null,
                Frequency.DAILY, other, ScheduleStatus.PLANNED, other, audit, audit)));
        assertThat(names(node)).isEqualTo(Set.of("id", "farmId", "barnId", "productionBatchId", "feedTypeId",
                "plannedQuantity", "scheduledTime", "startDate", "endDate", "frequency", "assignedMembershipId",
                "status", "createdBy", "createdAt", "updatedAt"));
        assertThat(node.get("barnId").isNull()).isTrue();
        assertThat(node.get("scheduledTime").asString()).isEqualTo("08:30:00");
    }

    @Test void feedLogProjectionExcludesAllFinancialFields() {
        var node = wire(mapper.feedLog(new FeedLog(id, farm, null, other, other, other,
                LocalDateTime.of(2026, 9, 21, 8, 30), LocalDateTime.of(2026, 9, 21, 8, 35),
                new BigDecimal("3.5"), "kg", new BigDecimal("3.500"), new BigDecimal("42"),
                new BigDecimal("9876543210.123456789"), "note", "VOIDED", "duplicate", other, audit, other, audit)));
        assertThat(names(node)).isEqualTo(Set.of("id", "farmId", "barnId", "productionBatchId", "feedTypeId",
                "scheduleId", "occurrenceAt", "fedAt", "quantity", "unit", "quantityKg", "note", "status",
                "voidReason", "voidedBy", "voidedAt", "createdBy", "createdAt"));
        assertThat(node.toString()).doesNotContain(
                "unitPrice", "costAmount", "referencePrice", "9876543210.123456789");
    }

    @Test void careProjectionsPreserveOperationalTextAndNullableScope() {
        var schedule = wire(mapper.careSchedule(new CareSchedule(id, farm, null, other, "Inspect",
                LocalDateTime.of(2026, 9, 21, 9, 0), Priority.HIGH, other, ScheduleStatus.PLANNED,
                other, audit, audit)));
        var record = wire(mapper.careRecord(new CareRecord(id, farm, null, other, id,
                LocalDateTime.of(2026, 9, 21, 9, 5), "Inspect", "Healthy", null, other, audit)));
        assertThat(names(schedule)).hasSize(12).contains("assignedMembershipId", "scheduledAt", "priority");
        assertThat(names(record)).isEqualTo(Set.of("id", "farmId", "barnId", "cattleId", "scheduleId",
                "performedAt", "content", "result", "note", "createdBy", "createdAt", "recordStatus", "recordVersion", "updatedAt"));
        assertThat(record.path("recordStatus").asString()).isEqualTo("ACTIVE");
        assertThat(record.path("recordVersion").asLong()).isZero();
        assertThat(record.path("updatedAt").asString()).isEqualTo(audit.toString());
        assertThat(schedule.get("barnId").isNull()).isTrue();
        assertThat(record.get("note").isNull()).isTrue();
    }

    @Test void vaccinationProjectionsPreserveTargetAndResultHistory() {
        var schedule = wire(mapper.vaccinationSchedule(new VaccinationSchedule(id, farm, TargetScope.CATTLE,
                null, "LSD vaccine", "LSD", "2 ml", LocalDate.of(2026, 9, 21), other,
                com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.ScheduleStatus.IN_PROGRESS,
                other, audit, audit)));
        var target = wire(mapper.vaccinationTarget(new VaccinationTarget(id, farm, id, other, true,
                TargetStatus.POSTPONED, "Rain", audit, audit)));
        var record = wire(mapper.vaccinationRecord(new VaccinationRecord(id, farm, other, id, id,
                "LSD vaccine", "2 ml", LocalDateTime.of(2026, 9, 21, 10, 0), "LOT-1", null, null,
                other, audit)));
        assertThat(names(schedule)).hasSize(13).contains("targetScope", "plannedDosage", "scheduledDate");
        assertThat(names(target)).isEqualTo(Set.of("id", "farmId", "scheduleId", "cattleId", "selected",
                "status", "reason", "createdAt", "updatedAt"));
        assertThat(names(record)).isEqualTo(Set.of("id", "farmId", "cattleId", "scheduleId", "targetId",
                "vaccineName", "dosage", "vaccinatedAt", "vaccineLot", "reaction", "note", "createdBy", "createdAt",
                "recordStatus", "recordVersion", "updatedAt"));
        assertThat(record.path("recordStatus").asString()).isEqualTo("ACTIVE");
        assertThat(record.path("recordVersion").asLong()).isZero();
    }

    @Test void workProjectionContainsOnlyOperationalTaskFields() {
        var node = wire(mapper.workTask(new WorkTask(id, farm, other, null, null,
                LocalDateTime.of(2026, 9, 21, 8, 30), other, "PLANNED", other, audit, audit,
                null,null,null,null,null,0,null,null,null,null,null,0)));
        assertThat(names(node)).isEqualTo(Set.of("id", "farmId", "feedingScheduleId", "careScheduleId",
                "vaccinationScheduleId", "scheduledAt", "assignedMembershipId", "status", "createdBy",
                "createdAt", "updatedAt", "sourceType", "title", "description", "dueAt", "priority",
                "progressPercent", "progressNote", "result", "cancellationReason", "startedAt", "completedAt", "version"));
    }

    @Test void vaccinationSessionLinkIsAdditiveWithoutPrivateReviewFields() {
        var node = wire(mapper.vaccinationRecord(new VaccinationRecord(id, farm, other, null, null,
                "LSD vaccine", "2 ml", LocalDateTime.of(2026, 9, 21, 10, 0), "LOT-1", null, null,
                other, audit, id)));
        assertThat(node.path("executionSessionId").asString()).isEqualTo(id.toString());
        assertThat(node.toString()).doesNotContain("samples", "reviewRequired", "reviewInputVersion",
                "latitude", "longitude", "downloadPath", "attachmentIds", "verificationStatus");
    }
}
