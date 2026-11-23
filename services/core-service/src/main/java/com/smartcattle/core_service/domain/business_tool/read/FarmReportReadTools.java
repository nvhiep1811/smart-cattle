package com.smartcattle.core_service.domain.business_tool.read;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.business_tool.api.SourceRef;
import com.smartcattle.core_service.domain.business_tool.api.ReadArguments;
import com.smartcattle.core_service.domain.business_tool.api.BusinessReadOperations.Result;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisDtos.DiagnosisRecordResponse;
import com.smartcattle.core_service.domain.diagnosis.workflow.DiagnosisService;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.GrowthResponse;
import com.smartcattle.core_service.domain.operations.expense.ExpenseDtos.Expense;
import com.smartcattle.core_service.domain.operations.expense.ExpenseService;
import com.smartcattle.core_service.domain.operations.fcr.FcrPolicy;
import com.smartcattle.core_service.domain.operations.fcr.FcrService;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.HealthRecord;
import com.smartcattle.core_service.domain.operations.health.HealthService;
import com.smartcattle.core_service.domain.reporting.dto.FatteningSummaryDtos;
import com.smartcattle.core_service.domain.reporting.service.FatteningSummaryService;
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
import com.smartcattle.core_service.domain.cattle.api.CattleCodeLookup;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component("agentFarmReportReadTools")
public class FarmReportReadTools {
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
    private final CattleCodeLookup cattleCodes;
    /** A lot by its name and the window between its two latest weigh rounds; absent in narrow unit tests. */
    private FcrLotLookup lots;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setLots(FcrLotLookup lots) {
        this.lots = lots;
    }

    private record FcrTarget(UUID batch, LocalDateTime from, LocalDateTime to) {}

    /** The lot (its UUID, or its name) and the period (as given, or between the lot's two latest weigh rounds). */
    private FcrTarget fcrTarget(UUID farmId, ReadArguments raw) {
        ReadArguments intent = ToolQueryPolicy.fcrLot(raw);
        UUID batch = intent.resourceId() != null ? parseUuid(intent.resourceId())
                : intent.search() != null && lots != null ? lots.byName(farmId, intent.search()) : null;
        if (batch == null) throw invalid();
        if (intent.from() != null) return new FcrTarget(batch, dateTime(intent.from()), dateTime(intent.to()));
        if (lots == null) throw invalid();
        var window = lots.latestRounds(farmId, batch);
        return new FcrTarget(batch, window.from(), window.to());
    }
    private final FatteningSummaryService fatteningSummaries;

    public FarmReportReadTools(FinancialSummaryService financialSummary, ExpenseService expenses, SalePlanService salePlans,
                               HealthService health, DiagnosisService diagnosis, GrowthReportService growthReports,
                               FcrService fcr, SaleTransactionService saleTransactions, HerdReportService herdReports,
                               HealthReportService healthReports, FeedingReportService feedingReports) {
        this(financialSummary, expenses, salePlans, health, diagnosis, growthReports, fcr, saleTransactions,
                herdReports, healthReports, feedingReports, null, null);
    }

    public FarmReportReadTools(FinancialSummaryService financialSummary, ExpenseService expenses, SalePlanService salePlans,
                               HealthService health, DiagnosisService diagnosis, GrowthReportService growthReports,
                               FcrService fcr, SaleTransactionService saleTransactions, HerdReportService herdReports,
                               HealthReportService healthReports, FeedingReportService feedingReports,
                               CattleCodeLookup cattleCodes) {
        this(financialSummary, expenses, salePlans, health, diagnosis, growthReports, fcr, saleTransactions,
                herdReports, healthReports, feedingReports, cattleCodes, null);
    }

    @Autowired
    public FarmReportReadTools(FinancialSummaryService financialSummary, ExpenseService expenses, SalePlanService salePlans,
                               HealthService health, DiagnosisService diagnosis, GrowthReportService growthReports,
                               FcrService fcr, SaleTransactionService saleTransactions, HerdReportService herdReports,
                               HealthReportService healthReports, FeedingReportService feedingReports,
                               CattleCodeLookup cattleCodes, FatteningSummaryService fatteningSummaries) {
        this.financialSummary = financialSummary;
        this.expenses = expenses;
        this.salePlans = salePlans;
        this.health = health;
        this.diagnosis = diagnosis;
        this.growthReports = growthReports;
        this.fcr = fcr;
        this.saleTransactions = saleTransactions;
        this.herdReports = herdReports;
        this.healthReports = healthReports;
        this.feedingReports = feedingReports;
        this.cattleCodes = cattleCodes;
        this.fatteningSummaries = fatteningSummaries;
    }

    public static boolean supports(String name) {
        return "finance.summary".equals(name) || "expense.list".equals(name)
                || "expense.get".equals(name) || "sale.plan.list".equals(name)
                || "sale.plan.get".equals(name) || "health.record.list".equals(name)
                || "health.record.get".equals(name) || "diagnosis.history".equals(name)
                || "growth.report".equals(name) || "fcr.summary".equals(name)
                || "fattening.summary".equals(name)
                || "sale.transaction.list".equals(name) || "sale.transaction.get".equals(name)
                || "herd.report".equals(name) || "health.report".equals(name)
                || "feeding.report".equals(name);
    }

    public Result execute(UUID farmId, ReadArguments intent) {
        if (farmId == null || intent == null
                || !supports(intent.toolName())
                // Only the FCR reads take a search: the lot's name (ToolQueryPolicy.fcrLot).
                || (intent.search() != null && !"fcr.summary".equals(intent.toolName())
                        && !"fattening.summary".equals(intent.toolName()))
                || (intent.cattleCode() != null && !"growth.report".equals(intent.toolName()))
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
            case "fattening.summary" -> fatteningSummary(farmId, intent);
            case "sale.transaction.list" -> listSaleTransactions(farmId, intent);
            case "sale.transaction.get" -> getSaleTransaction(farmId, intent);
            case "herd.report" -> herdReport(farmId, intent);
            case "health.report" -> healthReport(farmId, intent);
            case "feeding.report" -> feedingReport(farmId, intent);
            default -> throw invalid();
        };
    }

    private Result herdReport(UUID farmId, ReadArguments intent) {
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
        return new Result(intent.toolName(), reply, value, List.of());
    }

    private Map<String, Object> groupCount(GroupCount item) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("id", item.id());
        value.put("name", item.name());
        value.put("unassigned", item.unassigned());
        value.put("cattleCount", item.cattleCount());
        return value;
    }

    private Result healthReport(UUID farmId, ReadArguments intent) {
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
        return new Result(intent.toolName(), reply, value,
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

    private Result feedingReport(UUID farmId, ReadArguments intent) {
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
        return new Result(intent.toolName(), reply, value,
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

    private static void requireReportWindow(ReadArguments intent) {
        if (intent.resourceId() != null || intent.from() == null || intent.to() == null) throw invalid();
    }

    private Result summary(UUID farmId, ReadArguments intent) {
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
        return new Result(intent.toolName(), "Financial summary retrieved.", value, List.of());
    }

    private Result listExpenses(UUID farmId, ReadArguments intent) {
        requireList(intent);
        PageResponse<Expense> page = expenses.list(farmId, 0, 10);
        return new Result(intent.toolName(), "Expense records retrieved.",
                PageResponse.of(page.items().stream().map(this::expense).toList(), 0, 10,
                        page.page().totalElements()),
                page.items().stream().map(item -> new SourceRef("EXPENSE_RECORD", item.id())).toList());
    }

    private Result getExpense(UUID farmId, ReadArguments intent) {
        UUID id = requireGetId(intent);
        Expense item = expenses.get(farmId, id);
        return new Result(intent.toolName(), "Expense record retrieved.",
                expense(item), List.of(new SourceRef("EXPENSE_RECORD", item.id())));
    }

    private Result listSalePlans(UUID farmId, ReadArguments intent) {
        requireList(intent);
        PageResponse<Header> page = salePlans.list(farmId, 0, 10);
        return new Result(intent.toolName(), "Sale plans retrieved.",
                PageResponse.of(page.items().stream().map(this::salePlan).toList(), 0, 10,
                        page.page().totalElements()),
                page.items().stream().map(item -> new SourceRef("SALE_PLAN", item.id())).toList());
    }

    private Result getSalePlan(UUID farmId, ReadArguments intent) {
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
        return new Result(intent.toolName(), "Sale plan retrieved.",
                value, List.of(new SourceRef("SALE_PLAN", item.id())));
    }

    private Result listHealth(UUID farmId, ReadArguments intent) {
        requireList(intent);
        PageResponse<HealthRecord> page = health.healthRecords(farmId, 0, 10);
        return new Result(intent.toolName(), "Health observations retrieved.",
                PageResponse.of(page.items().stream().map(this::healthRecord).toList(), 0, 10,
                        page.page().totalElements()),
                page.items().stream().map(item -> new SourceRef("HEALTH_RECORD", item.id())).toList());
    }

    private Result getHealth(UUID farmId, ReadArguments intent) {
        HealthRecord item = health.getHealthRecord(farmId, requireGetId(intent));
        return new Result(intent.toolName(), "Health observation retrieved.",
                healthRecord(item), List.of(new SourceRef("HEALTH_RECORD", item.id())));
    }

    private Result diagnosisHistory(UUID farmId, ReadArguments intent) {
        UUID cattleId = requireGetId(intent);
        PageResponse<DiagnosisRecordResponse> page = diagnosis.history(farmId, cattleId, 0, 10);
        return new Result(intent.toolName(), "Preliminary image analysis history retrieved.",
                PageResponse.of(page.items().stream().map(this::diagnosisRecord).toList(), 0, 10,
                        page.page().totalElements()),
                page.items().stream().map(item -> new SourceRef("DIAGNOSIS_RECORD", item.id())).toList());
    }

    private Result growthReport(UUID farmId, ReadArguments intent) {
        UUID cattleId = CattleReadIdentifiers.optional(cattleCodes, farmId, intent, true);
        GrowthReportDto report = growthReports.report(farmId, date(intent.from()), date(intent.to()),
                cattleId, 0, 10);
        PageResponse<GrowthResponse> measurements = report.measurements();
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("from", report.from());
        value.put("to", report.to());
        value.put("measurements", PageResponse.of(measurements.items().stream()
                .map(this::growthMeasurement).toList(), 0, 10,
                measurements.page().totalElements()));
        return new Result(intent.toolName(), "Growth report retrieved.", value,
                measurements.items().stream()
                        .map(item -> new SourceRef("GROWTH_RECORD", item.id())).toList());
    }

    private Result fcrSummary(UUID farmId, ReadArguments intent) {
        var target = fcrTarget(farmId, intent);
        FcrPolicy.Result result = fcr.evaluateOperational(farmId, target.batch(), target.from(), target.to());
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("fcr", result.fcr());
        value.put("totalFeedKg", result.totalFeedKg());
        value.put("totalGainKg", result.totalGainKg());
        value.put("reasons", result.reasons());
        return new Result(intent.toolName(), "FCR summary retrieved.", value, List.of());
    }

    private Result fatteningSummary(UUID farmId, ReadArguments intent) {
        if (fatteningSummaries == null) throw invalid();
        var target = fcrTarget(farmId, intent);
        UUID batchId = target.batch();
        FatteningSummaryDtos.Summary summary = fatteningSummaries.summary(farmId, batchId, target.from(), target.to());
        Map<String, Object> herd = new LinkedHashMap<>();
        herd.put("currentActiveHeadcount", summary.herd().currentActiveHeadcount());
        herd.put("windowMemberCount", summary.herd().windowMemberCount());
        herd.put("soldInWindowCount", summary.herd().soldInWindowCount());
        herd.put("denominatorRule", summary.herd().denominatorRule());

        Map<String, Object> fcrMap = new LinkedHashMap<>();
        fcrMap.put("fcr", summary.fcr().fcr());
        fcrMap.put("totalFeedKg", summary.fcr().totalFeedKg());
        fcrMap.put("totalGainKg", summary.fcr().totalGainKg());
        fcrMap.put("reasons", summary.fcr().reasons());

        Map<String, Object> feeding = new LinkedHashMap<>();
        feeding.put("activeLogCount", summary.feeding().activeLogCount());
        feeding.put("convertedLogCount", summary.feeding().convertedLogCount());
        feeding.put("unconvertedLogCount", summary.feeding().unconvertedLogCount());
        feeding.put("knownQuantityKg", summary.feeding().knownQuantityKg());
        feeding.put("recordedFeedCost", summary.feeding().recordedFeedCost());

        Map<String, Object> healthSummary = new LinkedHashMap<>();
        healthSummary.put("observationCount", summary.health().observationCount());
        healthSummary.put("severeObservationCount", summary.health().severeObservationCount());
        healthSummary.put("treatmentCount", summary.health().treatmentCount());
        healthSummary.put("recordedTreatmentCost", summary.health().recordedTreatmentCost());
        healthSummary.put("unknownPriceTreatmentCount", summary.health().unknownPriceTreatmentCount());
        healthSummary.put("experimentalHealthIndexExcluded", summary.health().experimentalHealthIndexExcluded());
        healthSummary.put("experimentalHealthPolicyVersion", summary.health().experimentalHealthPolicyVersion());
        healthSummary.put("experimentalHealthLimitation", summary.health().experimentalHealthLimitation());

        Map<String, Object> financial = new LinkedHashMap<>();
        financial.put("currency", summary.financial().currency());
        financial.put("financialFromDate", summary.financial().financialFromDate());
        financial.put("financialToDate", summary.financial().financialToDate());
        financial.put("revenue", summary.financial().revenue());
        financial.put("directExpenses", summary.financial().directExpenses());
        financial.put("attributedCattleExpenses", summary.financial().attributedCattleExpenses());
        financial.put("identifiedExpenses", summary.financial().identifiedExpenses());
        financial.put("periodDifference", summary.financial().periodDifference());
        financial.put("unresolvedExpenseGroups", summary.financial().unresolvedExpenseGroups());
        financial.put("unresolvedSaleGroups", summary.financial().unresolvedSaleGroups());
        financial.put("interpretation", summary.financial().interpretation());
        financial.put("allocationPolicy", summary.financial().allocationPolicy());

        Map<String, Object> value = new LinkedHashMap<>();
        value.put("batchId", summary.batchId());
        value.put("batchName", summary.batchName());
        value.put("batchStatus", summary.batchStatus());
        value.put("from", summary.from());
        value.put("to", summary.to());
        value.put("herd", herd);
        value.put("fcr", fcrMap);
        value.put("feeding", feeding);
        value.put("health", healthSummary);
        value.put("financial", financial);

        var basis = summary.fcrBasis();
        Map<String, Object> basisMap = new LinkedHashMap<>();
        basisMap.put("animals", basis.animals());
        basisMap.put("joined", basis.joined());
        basisMap.put("sold", basis.sold());
        basisMap.put("exited", basis.exited());
        basisMap.put("movedOut", basis.movedOut());
        basisMap.put("exitedWithoutWeighing", basis.exitedWithoutWeighing());
        basisMap.put("missingWeightCount", basis.missingWeights().size());
        value.put("fcrBasis", basisMap);
        // Feed money per kg of feed and per kg gained: the prices the feedings were recorded at (FCR x price per kg).
        Map<String, Object> costs = new LinkedHashMap<>();
        var feedKg = summary.feeding().knownQuantityKg();
        var feedCost = summary.feeding().recordedFeedCost();
        var gain = summary.fcr().totalGainKg();
        costs.put("feedCostPerKgFeed", feedKg != null && feedKg.signum() > 0 && feedCost != null && feedCost.signum() > 0
                ? feedCost.divide(feedKg, 0, java.math.RoundingMode.HALF_UP) : null);
        costs.put("feedCostPerKgGain", gain != null && gain.signum() > 0 && feedCost != null && feedCost.signum() > 0
                ? feedCost.divide(gain, 0, java.math.RoundingMode.HALF_UP) : null);
        value.put("costs", costs);
        return new Result(intent.toolName(), "Fattening summary retrieved.", value,
                List.of(new SourceRef("PRODUCTION_BATCH", batchId)));
    }

    private Result listSaleTransactions(UUID farmId, ReadArguments intent) {
        requireList(intent);
        PageResponse<Sale> page = saleTransactions.list(farmId, 0, 10);
        return new Result(intent.toolName(), "Sale transactions retrieved.",
                PageResponse.of(page.items().stream().map(this::saleTransaction).toList(), 0, 10,
                        page.page().totalElements()),
                page.items().stream().map(item -> new SourceRef("SALE_TRANSACTION", item.id())).toList());
    }

    private Result getSaleTransaction(UUID farmId, ReadArguments intent) {
        Sale item = saleTransactions.get(farmId, requireGetId(intent));
        return new Result(intent.toolName(), "Sale transaction retrieved.",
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
        value.put("recordStatus", item.recordStatus());
        value.put("recordVersion", item.recordVersion());
        value.put("updatedAt", item.updatedAt());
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

    private static void requireList(ReadArguments intent) {
        if (intent.resourceId() != null || intent.from() != null || intent.to() != null) throw invalid();
    }

    private static UUID requireGetId(ReadArguments intent) {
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
