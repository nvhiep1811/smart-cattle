package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.domain.business_tool.api.BusinessReadOperations;
import com.smartcattle.core_service.domain.business_tool.api.ReadArguments;
import com.smartcattle.core_service.domain.business_tool.read.FarmReportReadTools;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.agent.api.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.business_tool.api.SourceRef;
import com.smartcattle.core_service.domain.diagnosis.workflow.DiagnosisService;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisDtos.DiagnosisRecordResponse;
import com.smartcattle.core_service.integration.ai.VisionResult;
import com.smartcattle.core_service.integration.ai.VisionAssessment;
import com.smartcattle.core_service.domain.operations.expense.ExpenseService;
import com.smartcattle.core_service.domain.operations.fcr.FcrService;
import com.smartcattle.core_service.domain.operations.fcr.FcrPolicy;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.Severity;
import com.smartcattle.core_service.domain.operations.health.HealthService;
import com.smartcattle.core_service.domain.reporting.dto.FeedingReportDtos.FeedLogRow;
import com.smartcattle.core_service.domain.reporting.dto.FeedingReportDtos.FeedTypeTotal;
import com.smartcattle.core_service.domain.reporting.dto.FeedingReportDtos;
import com.smartcattle.core_service.domain.reporting.service.FeedingReportService;
import com.smartcattle.core_service.domain.reporting.service.FinancialSummaryService;
import com.smartcattle.core_service.domain.reporting.service.GrowthReportService;
import com.smartcattle.core_service.domain.reporting.dto.HealthReportDtos.Observation;
import com.smartcattle.core_service.domain.reporting.dto.HealthReportDtos;
import com.smartcattle.core_service.domain.reporting.dto.HealthReportDtos.SeverityCount;
import com.smartcattle.core_service.domain.reporting.service.HealthReportService;
import com.smartcattle.core_service.domain.reporting.dto.HerdReportDtos.GroupCount;
import com.smartcattle.core_service.domain.reporting.dto.HerdReportDtos;
import com.smartcattle.core_service.domain.reporting.service.HerdReportService;
import com.smartcattle.core_service.domain.sales.service.SalePlanService;
import com.smartcattle.core_service.domain.sales.service.SaleTransactionService;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AgentFarmReportReadToolsTest {
    @Mock private FinancialSummaryService financialSummary;
    @Mock private ExpenseService expenses;
    @Mock private SalePlanService salePlans;
    @Mock private HealthService health;
    @Mock private DiagnosisService diagnosis;
    @Mock private GrowthReportService growthReports;
    @Mock private FcrService fcr;
    @Mock private SaleTransactionService saleTransactions;
    @Mock private HerdReportService herdReports;
    @Mock private HealthReportService healthReports;
    @Mock private FeedingReportService feedingReports;
    @InjectMocks private FarmReportReadTools tools;

    @Test
    void fcrUsesOperationalReadAndPreservesUnavailableRatioWithoutFinancialFields() {
        UUID farm = UUID.randomUUID(), batch = UUID.randomUUID();
        LocalDateTime from = LocalDateTime.parse("2026-09-01T00:00:00"), to = from.plusDays(1);
        when(fcr.evaluateOperational(farm, batch, from, to)).thenReturn(new FcrPolicy.Result(
                null, BigDecimal.ZERO, BigDecimal.ZERO, List.of(FcrPolicy.Reason.NO_FEED_DATA), List.of()));
        var result = tools.execute(farm, new ReadArguments("fcr.summary", batch.toString(),
                null, "2026-09-01T00:00:00", "2026-09-02T00:00:00", null, null));
        var data = (Map<?, ?>) result.data();
        assertThat(data.keySet()).hasSize(4);
        assertThat(data.get("fcr")).isNull();
        assertThat(data.get("totalFeedKg")).isEqualTo(BigDecimal.ZERO);
        assertThat(data.get("totalGainKg")).isEqualTo(BigDecimal.ZERO);
        assertThat(data.get("reasons")).isEqualTo(List.of(FcrPolicy.Reason.NO_FEED_DATA));
        verify(fcr).evaluateOperational(farm, batch, from, to);
    }

    @Test
    void healthyNeedsReviewAndLegacyAssessmentRemainNonClinical() {
        UUID farm = UUID.randomUUID(), cattle = UUID.randomUUID();
        for (VisionAssessment assessment : List.of(VisionAssessment.unavailable(null), VisionAssessment.legacy())) {
            var result = new VisionResult(VisionResult.Label.HEALTHY, 99, "test-model", "Healthy", "Reference only",
                    true, 1, "Not a clinical diagnosis", assessment);
            var row = new DiagnosisRecordResponse(UUID.randomUUID(), cattle, UUID.randomUUID(), result, Instant.EPOCH, Instant.EPOCH);
            when(diagnosis.history(farm, cattle, 0, 10)).thenReturn(PageResponse.of(List.of(row), 0, 10, 1));
            var read = tools.execute(farm, new ReadArguments("diagnosis.history", cattle.toString(), null, null, null, null, null));
            var projected = (Map<?, ?>) ((PageResponse<?>) read.data()).items().getFirst();
            assertThat(projected.get("assessmentStatus")).isEqualTo(assessment.status());
            assertThat(projected.get("warningCodes")).isEqualTo(assessment.reasonCodes());
            assertThat(projected.get("preliminary")).isEqualTo(true);
        }
    }

    @Test
    void herdReportReturnsStatusAndAtMostTenGroupsPerDimension() {
        UUID farm = UUID.randomUUID();
        List<GroupCount> barns = groups("Barn", 11);
        List<GroupCount> batches = groups("Batch", 2);
        HerdReportDtos.Report report = new HerdReportDtos.Report(farm, Instant.parse("2026-09-29T10:00:00Z"),
                120, 100, 12, 8, barns, batches);
        when(herdReports.report(farm)).thenReturn(report);

        BusinessReadOperations.Result result = tools.execute(farm, intent("herd.report", null, null));

        assertThat(result.toolName()).isEqualTo("herd.report");
        assertThat(result.sources()).isEmpty();
        Map<?, ?> data = (Map<?, ?>) result.data();
        assertThat(data.get("totalCattleCount")).isEqualTo(120L);
        assertThat(data.get("activeCattleCount")).isEqualTo(100L);
        assertThat(data.get("soldCattleCount")).isEqualTo(12L);
        assertThat(data.get("exitedCattleCount")).isEqualTo(8L);
        assertThat(data.get("byBarnGroupCount")).isEqualTo(11);
        assertThat(data.get("byBarnTruncated")).isEqualTo(true);
        assertThat(data.get("byProductionBatchGroupCount")).isEqualTo(2);
        assertThat(data.get("byProductionBatchTruncated")).isEqualTo(false);
        assertThat((List<?>) data.get("byBarn")).hasSize(10);
        assertThat((List<?>) data.get("byProductionBatch")).hasSize(2);
        verify(herdReports).report(farm);
    }

    @Test
    void healthReportUsesExactWindowAndReturnsOnlyTenProjectedObservations() {
        UUID farm = UUID.randomUUID();
        UUID observationId = UUID.randomUUID();
        UUID cattleId = UUID.randomUUID();
        LocalDate from = LocalDate.parse("2026-01-01");
        LocalDate to = LocalDate.parse("2026-02-01");
        Observation observation = new Observation(observationId, cattleId,
                LocalDateTime.parse("2026-01-12T08:30:00"), "cough", new BigDecimal("39.2"),
                Severity.MODERATE, "monitor", "private note not exposed to Agent");
        HealthReportDtos.Report report = new HealthReportDtos.Report(farm, from, to, 18,
                List.of(new SeverityCount(Severity.MILD, 3),
                        new SeverityCount(Severity.MODERATE, 10),
                        new SeverityCount(Severity.SEVERE, 5)),
                2, 4, PageResponse.of(List.of(observation), 0, 10, 18));
        when(healthReports.report(farm, from, to, 0, 10)).thenReturn(report);

        BusinessReadOperations.Result result = tools.execute(farm, intent("health.report", from.toString(), to.toString()));

        Map<?, ?> data = (Map<?, ?>) result.data();
        assertThat(data.get("observationCount")).isEqualTo(18L);
        assertThat(data.get("treatmentCount")).isEqualTo(2L);
        assertThat(data.get("vaccinationCount")).isEqualTo(4L);
        assertThat(result.sources()).containsExactly(
                new SourceRef("HEALTH_RECORD", observationId));
        PageResponse<?> observations = (PageResponse<?>) data.get("observations");
        assertThat(observations.items()).hasSize(1);
        assertThat(observations.items().getFirst()).isInstanceOf(Map.class);
        Map<?, ?> projected = (Map<?, ?>) observations.items().getFirst();
        assertThat(projected.get("severity")).isEqualTo(Severity.MODERATE);
        assertThat(projected.containsKey("note")).isFalse();
        verify(healthReports).report(farm, from, to, 0, 10);
    }

    @Test
    void feedingReportUsesExactWindowAndSignalsCappedFeedGroups() {
        UUID farm = UUID.randomUUID();
        LocalDate from = LocalDate.parse("2026-01-01");
        LocalDate to = LocalDate.parse("2026-02-01");
        List<FeedTypeTotal> totals = new ArrayList<>();
        for (int index = 0; index < 11; index++) {
            totals.add(new FeedTypeTotal(UUID.randomUUID(), "Feed " + index, "kg",
                    BigDecimal.TEN, BigDecimal.TEN, 1, 0, BigDecimal.ONE));
        }
        UUID logId = UUID.randomUUID();
        UUID feedTypeId = UUID.randomUUID();
        FeedLogRow log = new FeedLogRow(logId, feedTypeId, "kg",
                LocalDateTime.parse("2026-01-10T08:00:00"), BigDecimal.TEN,
                BigDecimal.TEN, BigDecimal.ONE, BigDecimal.TEN, null, null, "daily ration");
        FeedingReportDtos.Report report = new FeedingReportDtos.Report(farm, from, to, 21, new BigDecimal("21.00"),
                totals, PageResponse.of(List.of(log), 0, 10, 21));
        when(feedingReports.report(farm, from, to, 0, 10)).thenReturn(report);

        BusinessReadOperations.Result result = tools.execute(farm, intent("feeding.report", from.toString(), to.toString()));

        Map<?, ?> data = (Map<?, ?>) result.data();
        assertThat(data.get("activeLogCount")).isEqualTo(21L);
        assertThat(data.get("totalCost")).isEqualTo(new BigDecimal("21.00"));
        assertThat(data.get("byFeedTypeGroupCount")).isEqualTo(11);
        assertThat(data.get("byFeedTypeTruncated")).isEqualTo(true);
        assertThat((List<?>) data.get("byFeedType")).hasSize(10);
        assertThat(result.sources()).containsExactly(new SourceRef("FEED_LOG", logId));
        verify(feedingReports).report(farm, from, to, 0, 10);
    }

    private static List<GroupCount> groups(String prefix, int count) {
        List<GroupCount> result = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            result.add(new GroupCount(UUID.randomUUID(), prefix + " " + index, false, index + 1));
        }
        return result;
    }

    private static ReadArguments intent(String tool, String from, String to) {
        return new ReadArguments(tool, null, null, from, to, null, null);
    }
}
