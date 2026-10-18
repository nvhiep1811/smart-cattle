package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.agent.AgentDtos.ReplyKind;
import com.smartcattle.core_service.domain.agent.AgentDtos.SourceRef;
import com.smartcattle.core_service.domain.diagnosis.DiagnosisDtos.DiagnosisRecordResponse;
import com.smartcattle.core_service.domain.diagnosis.DiagnosisService;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.GrowthResponse;
import com.smartcattle.core_service.domain.operations.expense.ExpenseDtos.Expense;
import com.smartcattle.core_service.domain.operations.expense.ExpenseService;
import com.smartcattle.core_service.domain.operations.fcr.FcrPolicy;
import com.smartcattle.core_service.domain.operations.fcr.FcrService;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.HealthRecord;
import com.smartcattle.core_service.domain.operations.health.HealthService;
import com.smartcattle.core_service.domain.operations.shared.OperationsRepository.Table;
import com.smartcattle.core_service.domain.reporting.dto.FeedingReportDtos.FeedLogRow;
import com.smartcattle.core_service.domain.reporting.dto.FeedingReportDtos.FeedTypeTotal;
import com.smartcattle.core_service.domain.reporting.dto.FeedingReportDtos;
import com.smartcattle.core_service.domain.reporting.service.FeedingReportService;
import com.smartcattle.core_service.domain.reporting.dto.FinancialSummaryDtos.Summary;
import com.smartcattle.core_service.domain.reporting.service.FinancialSummaryService;
import com.smartcattle.core_service.domain.reporting.dto.GrowthReportDto;
import com.smartcattle.core_service.domain.reporting.service.GrowthReportService;
import com.smartcattle.core_service.domain.reporting.dto.HealthReportDtos.Observation;
import com.smartcattle.core_service.domain.reporting.dto.HealthReportDtos.SeverityCount;
import com.smartcattle.core_service.domain.reporting.dto.HealthReportDtos;
import com.smartcattle.core_service.domain.reporting.service.HealthReportService;
import com.smartcattle.core_service.domain.reporting.dto.HerdReportDtos.GroupCount;
import com.smartcattle.core_service.domain.reporting.dto.HerdReportDtos;
import com.smartcattle.core_service.domain.reporting.service.HerdReportService;
import com.smartcattle.core_service.domain.sales.dto.SalePlanDtos.Header;
import com.smartcattle.core_service.domain.sales.dto.SalePlanDtos.Plan;
import com.smartcattle.core_service.domain.sales.service.SalePlanService;
import com.smartcattle.core_service.domain.sales.dto.SaleTransactionDtos.Sale;
import com.smartcattle.core_service.domain.sales.service.SaleTransactionService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class AgentFarmReportReadTools {
    private static final int MAX_REPORT_ITEMS = 10;

    private final FinancialSummaryService financialSummary;
    private final ExpenseService expenses;
    private final SalePlanService salePlans;
    private final HealthService health;
    private final DiagnosisService diagnosis;
    private final GrowthReportService growthReports;
    private final FcrService fcr;
    private final SaleTransactionService saleTransactions;
    private final HerdReportService herdReports;
    private final HealthReportService healthReports;
    private final FeedingReportService feedingReports;

    public static boolean supports(String name) {
        return "finance.summary".equals(name) || "expense.list".equals(name)
                || "expense.get".equals(name) || "sale.plan.list".equals(name)
                || "sale.plan.get".equals(name) || "health.record.list".equals(name)
                || "health.record.get".equals(name) || "diagnosis.history".equals(name)
                || "growth.report".equals(name) || "fcr.summary".equals(name)
                || "sale.transaction.list".equals(name) || "sale.transaction.get".equals(name)
                || "herd.report".equals(name) || "health.report".equals(name)
                || "feeding.report".equals(name);
    }

    public AgentReadTools.Result execute(UUID farmId, AgentIntent intent) {
        if (farmId == null || intent == null || intent.kind() != ReplyKind.READ
                || !supports(intent.toolName()) || intent.search() != null
                || intent.unreadOnly() != null || intent.missingField() != null) {
            throw invalid();
        }
        return switch (intent.toolName()) {
            case "finance.summary" -> summary(farmId, intent);
            case "expense.list" -> listExpenses(farmId, intent);
            case "expense.get" -> getExpense(farmId, intent);
            case "sale.plan.list" -> listSalePlans(farmId, intent);
            case "sale.plan.get" -> getSalePlan(farmId, intent);
            case "health.record.list" -> listHealth(farmId, intent);
            case "health.record.get" -> getHealth(farmId, intent);
            case "diagnosis.history" -> diagnosisHistory(farmId, intent);
            case "growth.report" -> growthReport(farmId, intent);
            case "fcr.summary" -> fcrSummary(farmId, intent);
            case "sale.transaction.list" -> listSaleTransactions(farmId, intent);
            case "sale.transaction.get" -> getSaleTransaction(farmId, intent);
            case "herd.report" -> herdReport(farmId, intent);
            case "health.report" -> healthReport(farmId, intent);
            case "feeding.report" -> feedingReport(farmId, intent);
            default -> throw invalid();
        };
    }

    private AgentReadTools.Result herdReport(UUID farmId, AgentIntent intent) {
        if (intent.resourceId() != null || intent.from() != null || intent.to() != null) throw invalid();
        HerdReportDtos.Report report = herdReports.report(farmId);
        List<Map<String, Object>> byBarn = report.byBarn().stream().limit(MAX_REPORT_ITEMS)
                .map(this::groupCount).toList();
        List<Map<String, Object>> byBatch = report.byProductionBatch().stream().limit(MAX_REPORT_ITEMS)
                .map(this::groupCount).toList();
        boolean barnsTruncated = report.byBarn().size() > MAX_REPORT_ITEMS;
        boolean batchesTruncated = report.byProductionBatch().size() > MAX_REPORT_ITEMS;
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("generatedAt", report.generatedAt());
        value.put("totalCattleCount", report.totalCattleCount());
        value.put("activeCattleCount", report.activeCattleCount());
        value.put("soldCattleCount", report.soldCattleCount());
        value.put("exitedCattleCount", report.exitedCattleCount());
        value.put("byBarn", byBarn);
        value.put("byBarnGroupCount", report.byBarn().size());
        value.put("byBarnTruncated", barnsTruncated);
        value.put("byProductionBatch", byBatch);
        value.put("byProductionBatchGroupCount", report.byProductionBatch().size());
        value.put("byProductionBatchTruncated", batchesTruncated);
        String reply = barnsTruncated || batchesTruncated
                ? "Herd report retrieved; group breakdowns are capped at 10. Open Reports for the full breakdown."
                : "Herd report retrieved.";
        return new AgentReadTools.Result(intent.toolName(), reply, value, List.of());
    }

    private Map<String, Object> groupCount(GroupCount item) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("id", item.id());
        value.put("name", item.name());
        value.put("unassigned", item.unassigned());
        value.put("cattleCount", item.cattleCount());
        return value;
    }

    private AgentReadTools.Result healthReport(UUID farmId, AgentIntent intent) {
        requireReportWindow(intent);
        LocalDate from = date(intent.from());
        LocalDate to = date(intent.to());
        HealthReportDtos.Report report = healthReports.report(farmId, from, to, 0, MAX_REPORT_ITEMS);
        List<Map<String, Object>> severityCounts = report.bySeverity().stream()
                .map(this::severityCount).toList();
        List<Map<String, Object>> observations = report.observations().items().stream()
                .map(this::reportObservation).toList();
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("from", report.from());
        value.put("to", report.to());
        value.put("observationCount", report.observationCount());
        value.put("bySeverity", severityCounts);
        value.put("treatmentCount", report.treatmentCount());
        value.put("vaccinationCount", report.vaccinationCount());
        value.put("observations", PageResponse.of(observations, 0, MAX_REPORT_ITEMS,
                report.observations().page().totalElements()));
        boolean truncated = report.observations().page().totalElements() > observations.size();
        String reply = truncated
                ? "Health report retrieved; observation details are limited to 10."
                : "Health report retrieved.";
        return new AgentReadTools.Result(intent.toolName(), reply, value,
                report.observations().items().stream()
                        .map(item -> new SourceRef("HEALTH_RECORD", item.id())).toList());
    }

    private Map<String, Object> severityCount(SeverityCount item) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("severity", item.severity());
        value.put("count", item.count());
        return value;
    }

    private Map<String, Object> reportObservation(Observation item) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("id", item.id());
        value.put("cattleId", item.cattleId());
        value.put("observedAt", item.observedAt());
        value.put("symptoms", clipped(item.symptoms()));
        value.put("temperature", item.temperature());
        value.put("severity", item.severity());
        value.put("followUp", clipped(item.followUp()));
        return value;
    }

    private AgentReadTools.Result feedingReport(UUID farmId, AgentIntent intent) {
        requireReportWindow(intent);
        LocalDate from = date(intent.from());
        LocalDate to = date(intent.to());
        FeedingReportDtos.Report report = feedingReports.report(farmId, from, to, 0, MAX_REPORT_ITEMS);
        List<Map<String, Object>> grouped = report.byFeedType().stream().limit(MAX_REPORT_ITEMS)
                .map(this::feedTypeTotal).toList();
        List<Map<String, Object>> logs = report.logs().items().stream().map(this::feedLog).toList();
        boolean groupsTruncated = report.byFeedType().size() > MAX_REPORT_ITEMS;
        boolean logsTruncated = report.logs().page().totalElements() > logs.size();
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("from", report.from());
        value.put("to", report.to());
        value.put("activeLogCount", report.activeLogCount());
        value.put("totalCost", report.totalCost());
        value.put("byFeedType", grouped);
        value.put("byFeedTypeGroupCount", report.byFeedType().size());
        value.put("byFeedTypeTruncated", groupsTruncated);
        value.put("logs", PageResponse.of(logs, 0, MAX_REPORT_ITEMS, report.logs().page().totalElements()));
        String reply = groupsTruncated || logsTruncated
                ? "Feeding report retrieved; group and log details are capped at 10."
                : "Feeding report retrieved.";
        return new AgentReadTools.Result(intent.toolName(), reply, value,
                report.logs().items().stream().map(item -> new SourceRef("FEED_LOG", item.id())).toList());
    }

    private Map<String, Object> feedTypeTotal(FeedTypeTotal item) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("feedTypeId", item.feedTypeId());
        value.put("currentName", item.currentName());
        value.put("unit", item.unit());
        value.put("totalQuantity", item.totalQuantity());
        value.put("knownQuantityKg", item.knownQuantityKg());
        value.put("convertedLogCount", item.convertedLogCount());
        value.put("unconvertedLogCount", item.unconvertedLogCount());
        value.put("totalCost", item.totalCost());
        return value;
    }

    private Map<String, Object> feedLog(FeedLogRow item) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("id", item.id());
        value.put("feedTypeId", item.feedTypeId());
        value.put("unit", item.unit());
        value.put("fedAt", item.fedAt());
        value.put("quantity", item.quantity());
        value.put("quantityKg", item.quantityKg());
        value.put("costAmount", item.costAmount());
        return value;
    }

    private static void requireReportWindow(AgentIntent intent) {
        if (intent.resourceId() != null || intent.from() == null || intent.to() == null) throw invalid();
    }

    private AgentReadTools.Result summary(UUID farmId, AgentIntent intent) {
        if (intent.resourceId() != null) throw invalid();
        LocalDate from = date(intent.from());
        LocalDate to = date(intent.to());
        Summary summary = financialSummary.summary(farmId, from, to);
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("from", summary.from());
        value.put("to", summary.to());
        value.put("currency", summary.currency());
        value.put("transactionCount", summary.transactionCount());
        value.put("cattleSoldCount", summary.cattleSoldCount());
        value.put("revenue", summary.revenue());
        value.put("expenses", summary.expenses());
        value.put("periodDifference", summary.periodDifference());
        value.put("interpretation", summary.interpretation());
        return new AgentReadTools.Result(intent.toolName(), "Financial summary retrieved.", value, List.of());
    }

    private AgentReadTools.Result listExpenses(UUID farmId, AgentIntent intent) {
        requireList(intent);
        PageResponse<Expense> page = expenses.list(farmId, 0, 10);
        return new AgentReadTools.Result(intent.toolName(), "Expense records retrieved.",
                PageResponse.of(page.items().stream().map(this::expense).toList(), 0, 10,
                        page.page().totalElements()),
                page.items().stream().map(item -> new SourceRef("EXPENSE_RECORD", item.id())).toList());
    }

    private AgentReadTools.Result getExpense(UUID farmId, AgentIntent intent) {
        UUID id = requireGetId(intent);
        Expense item = expenses.get(farmId, id);
        return new AgentReadTools.Result(intent.toolName(), "Expense record retrieved.",
                expense(item), List.of(new SourceRef("EXPENSE_RECORD", item.id())));
    }

    private AgentReadTools.Result listSalePlans(UUID farmId, AgentIntent intent) {
        requireList(intent);
        PageResponse<Header> page = salePlans.list(farmId, 0, 10);
        return new AgentReadTools.Result(intent.toolName(), "Sale plans retrieved.",
                PageResponse.of(page.items().stream().map(this::salePlan).toList(), 0, 10,
                        page.page().totalElements()),
                page.items().stream().map(item -> new SourceRef("SALE_PLAN", item.id())).toList());
    }

    private AgentReadTools.Result getSalePlan(UUID farmId, AgentIntent intent) {
        Plan item = salePlans.get(farmId, requireGetId(intent));
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("id", item.id());
        value.put("name", item.name());
        value.put("expectedSaleDate", item.expectedSaleDate());
        value.put("status", item.status());
        if (item.estimate() != null) {
            Map<String, Object> estimate = new LinkedHashMap<>();
            estimate.put("currency", item.estimate().currency());
            estimate.put("cattleCount", item.estimate().cattleCount());
            estimate.put("totalExpectedWeightKg", item.estimate().totalExpectedWeightKg());
            estimate.put("totalExpectedRevenue", item.estimate().totalExpectedRevenue());
            value.put("estimate", estimate);
        }
        return new AgentReadTools.Result(intent.toolName(), "Sale plan retrieved.",
                value, List.of(new SourceRef("SALE_PLAN", item.id())));
    }

    private AgentReadTools.Result listHealth(UUID farmId, AgentIntent intent) {
        requireList(intent);
        PageResponse<HealthRecord> page = health.list(farmId, 0, 10, Table.HEALTH_RECORD,
                HealthRecord.class);
        return new AgentReadTools.Result(intent.toolName(), "Health observations retrieved.",
                PageResponse.of(page.items().stream().map(this::healthRecord).toList(), 0, 10,
                        page.page().totalElements()),
                page.items().stream().map(item -> new SourceRef("HEALTH_RECORD", item.id())).toList());
    }

    private AgentReadTools.Result getHealth(UUID farmId, AgentIntent intent) {
        HealthRecord item = health.get(farmId, requireGetId(intent), Table.HEALTH_RECORD,
                HealthRecord.class);
        return new AgentReadTools.Result(intent.toolName(), "Health observation retrieved.",
                healthRecord(item), List.of(new SourceRef("HEALTH_RECORD", item.id())));
    }

    private AgentReadTools.Result diagnosisHistory(UUID farmId, AgentIntent intent) {
        UUID cattleId = requireGetId(intent);
        PageResponse<DiagnosisRecordResponse> page = diagnosis.history(farmId, cattleId, 0, 10);
        return new AgentReadTools.Result(intent.toolName(), "Preliminary image analysis history retrieved.",
                PageResponse.of(page.items().stream().map(this::diagnosisRecord).toList(), 0, 10,
                        page.page().totalElements()),
                page.items().stream().map(item -> new SourceRef("DIAGNOSIS_RECORD", item.id())).toList());
    }

    private AgentReadTools.Result growthReport(UUID farmId, AgentIntent intent) {
        GrowthReportDto report = growthReports.report(farmId, date(intent.from()), date(intent.to()),
                intent.resourceId() == null ? null : parseUuid(intent.resourceId()), 0, 10);
        PageResponse<GrowthResponse> measurements = report.measurements();
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("from", report.from());
        value.put("to", report.to());
        value.put("measurements", PageResponse.of(measurements.items().stream()
                .map(this::growthMeasurement).toList(), 0, 10,
                measurements.page().totalElements()));
        return new AgentReadTools.Result(intent.toolName(), "Growth report retrieved.", value,
                measurements.items().stream()
                        .map(item -> new SourceRef("GROWTH_RECORD", item.id())).toList());
    }

    private AgentReadTools.Result fcrSummary(UUID farmId, AgentIntent intent) {
        if (intent.resourceId() == null) throw invalid();
        UUID batchId = parseUuid(intent.resourceId());
        FcrPolicy.Result result = fcr.evaluateOperational(farmId, batchId, dateTime(intent.from()), dateTime(intent.to()));
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("fcr", result.fcr());
        value.put("totalFeedKg", result.totalFeedKg());
        value.put("totalGainKg", result.totalGainKg());
        value.put("reasons", result.reasons());
        return new AgentReadTools.Result(intent.toolName(), "FCR summary retrieved.", value, List.of());
    }

    private AgentReadTools.Result listSaleTransactions(UUID farmId, AgentIntent intent) {
        requireList(intent);
        PageResponse<Sale> page = saleTransactions.list(farmId, 0, 10);
        return new AgentReadTools.Result(intent.toolName(), "Sale transactions retrieved.",
                PageResponse.of(page.items().stream().map(this::saleTransaction).toList(), 0, 10,
                        page.page().totalElements()),
                page.items().stream().map(item -> new SourceRef("SALE_TRANSACTION", item.id())).toList());
    }

    private AgentReadTools.Result getSaleTransaction(UUID farmId, AgentIntent intent) {
        Sale item = saleTransactions.get(farmId, requireGetId(intent));
        return new AgentReadTools.Result(intent.toolName(), "Sale transaction retrieved.",
                saleTransaction(item), List.of(new SourceRef("SALE_TRANSACTION", item.id())));
    }

    private Map<String, Object> growthMeasurement(GrowthResponse item) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("id", item.id());
        value.put("cattleId", item.cattleId());
        value.put("measuredAt", item.measuredAt());
        value.put("weightKg", item.weightKg());
        value.put("adgKgPerDay", item.adgKgPerDay());
        return value;
    }

    private Map<String, Object> saleTransaction(Sale item) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("id", item.id());
        value.put("soldAt", item.soldAt());
        value.put("cattleCount", item.cattleCount());
        value.put("totalWeightKg", item.totalWeightKg());
        value.put("totalAmount", item.totalAmount());
        return value;
    }

    private Map<String, Object> healthRecord(HealthRecord item) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("id", item.id());
        value.put("cattleId", item.cattleId());
        value.put("observedAt", item.observedAt());
        value.put("symptoms", clipped(item.symptoms()));
        value.put("temperature", item.temperature());
        value.put("severity", item.severity());
        value.put("followUp", clipped(item.followUp()));
        return value;
    }

    private Map<String, Object> diagnosisRecord(DiagnosisRecordResponse item) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("id", item.id());
        value.put("cattleId", item.cattleId());
        value.put("analyzedAt", item.analyzedAt());
        value.put("predictedLabel", item.result().predictedLabel());
        value.put("confidence", item.result().confidence());
        value.put("modelVersion", item.result().modelVersion());
        value.put("isHealthy", item.result().isHealthy());
        value.put("disclaimer", clipped(item.result().disclaimer()));
        value.put("preliminary", true);
        value.put("assessmentStatus", item.result().assessment().status());
        value.put("warningCodes", item.result().assessment().reasonCodes());
        value.put("policyVersion", item.result().assessment().policyVersion());
        return value;
    }

    private Map<String, Object> expense(Expense item) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("id", item.id());
        value.put("category", item.category());
        value.put("amount", item.amount());
        value.put("incurredDate", item.incurredDate());
        value.put("description", clipped(item.description()));
        value.put("status", item.status());
        return value;
    }

    private Map<String, Object> salePlan(Header item) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("id", item.id());
        value.put("name", item.name());
        value.put("expectedSaleDate", item.expectedSaleDate());
        value.put("status", item.status());
        return value;
    }

    private static void requireList(AgentIntent intent) {
        if (intent.resourceId() != null || intent.from() != null || intent.to() != null) throw invalid();
    }

    private static UUID requireGetId(AgentIntent intent) {
        if (intent.from() != null || intent.to() != null || intent.resourceId() == null) throw invalid();
        return parseUuid(intent.resourceId());
    }

    private static UUID parseUuid(String raw) {
        try {
            UUID id = UUID.fromString(raw);
            if (!id.toString().equalsIgnoreCase(raw)) throw invalid();
            return id;
        } catch (IllegalArgumentException exception) {
            throw invalid();
        }
    }

    private static String clipped(String value) {
        return value == null ? null : value.substring(0, Math.min(300, value.length()));
    }

    private static LocalDate date(String value) {
        if (value == null || !value.matches("\\d{4}-\\d{2}-\\d{2}")) throw invalid();
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException exception) {
            throw invalid();
        }
    }

    private static LocalDateTime dateTime(String value) {
        if (value == null || !value.matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}"))
            throw invalid();
        try {
            return LocalDateTime.parse(value);
        } catch (DateTimeParseException exception) {
            throw invalid();
        }
    }

    private static AppException invalid() {
        return new AppException(ErrorCode.INVALID_INPUT, "Invalid agent report arguments");
    }
}
