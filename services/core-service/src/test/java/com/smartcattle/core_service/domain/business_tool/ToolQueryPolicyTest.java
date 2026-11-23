package com.smartcattle.core_service.domain.business_tool;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.api.ReadArguments;
import com.smartcattle.core_service.domain.business_tool.api.ToolQuery;
import com.smartcattle.core_service.domain.business_tool.read.ToolQueryPolicy;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ToolQueryPolicyTest {
    private static final String ID = "00000000-0000-0000-0000-000000000001";

    @Test void parsedQueryKeepsUuidTypedAndDateWindowDistinctFromTimestampWindow() {
        var growth = ToolQueryPolicy.parse(new ReadArguments("growth.report", ID, null, "2026-09-01", "2026-10-01", null, null));
        assertThat(growth.resourceId()).isEqualTo(UUID.fromString(ID));
        assertThat(growth.window()).isEqualTo(new ToolQuery.Dates(LocalDate.of(2026, 9, 1), LocalDate.of(2026, 10, 1)));
        assertThat(growth.arguments().from()).isEqualTo("2026-09-01");
        var availability = ToolQueryPolicy.parse(new ReadArguments("work.availability", null, null,
                "2026-10-23T08:00:00", "2026-10-23T09:00:00", null, null));
        assertThat(availability.window()).isEqualTo(new ToolQuery.Times(LocalDateTime.of(2026, 10, 23, 8, 0),
                LocalDateTime.of(2026, 10, 23, 9, 0)));
        assertThat(availability.arguments().from()).isEqualTo("2026-10-23T08:00:00");
    }

    @Test void availabilityCannotBroadenToZeroReverseOrMoreThanOneDay() {
        for (String to : List.of("2026-10-23T08:00:00", "2026-10-23T07:59:59", "2026-10-24T08:00:01")) {
            assertThatThrownBy(() -> ToolQueryPolicy.parse(new ReadArguments("work.availability", null, null,
                    "2026-10-23T08:00:00", to, null, null))).isInstanceOfSatisfying(AppException.class,
                    failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
        }
        assertThatCode(() -> ToolQueryPolicy.parse(new ReadArguments("work.availability", null, null,
                "2026-10-23T08:00:00", "2026-10-24T08:00:00", null, null))).doesNotThrowAnyException();
    }

    @Test void businessTimestampsRejectOffsetsFractionsAndMinuteOnlyRepresentations() {
        for (String from : List.of("2026-10-23T08:00:00Z", "2026-10-23T08:00:00+07:00", "2026-10-23T08:00:00.1", "2026-10-23T08:00")) {
            assertThatThrownBy(() -> ToolQueryPolicy.parse(new ReadArguments("work.availability", null, null,
                    from, "2026-10-23T09:00:00", null, null))).isInstanceOf(AppException.class);
        }
    }

    @Test void typedWindowCannotRoundFractionalSecondsIntoAnAllowedBusinessWindow() {
        var query = new ToolQuery("work.availability", null, null, new ToolQuery.Times(
                LocalDateTime.of(2026, 10, 23, 8, 0, 0, 1), LocalDateTime.of(2026, 10, 23, 9, 0)), null);
        assertThatThrownBy(() -> ToolQueryPolicy.parse(query.arguments())).isInstanceOfSatisfying(AppException.class,
                failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
    }

    @Test void legacyCattleIdRemainsPermissiveButTypedProviderGrammarStillRejectsShortUuid() {
        var legacy = new ReadArguments("cattle.get", "1-1-1-1-1", null, null, null, null, null);
        assertThat(ToolQueryPolicy.parse(legacy).resourceId()).isEqualTo(UUID.fromString("00000001-0001-0001-0001-000000000001"));
        assertThatThrownBy(() -> ToolQueryPolicy.validateRead(legacy)).isInstanceOfSatisfying(AppException.class,
                failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
        assertThatThrownBy(() -> ToolQueryPolicy.parse(new ReadArguments("barn.get", "1-1-1-1-1", null, null, null, null, null)))
                .isInstanceOf(AppException.class);
    }

    @Test void legacyCattleSearchStillValidatesItsTrimmedLengthAndIgnoresUnusedFields() {
        var legacy = ToolQueryPolicy.parse(new ReadArguments("cattle.list", null, " " + "x".repeat(80) + " ",
                "unused", "unused", true, "unused"));
        assertThat(legacy.search()).isEqualTo(" " + "x".repeat(80) + " ");
        assertThat(legacy.window()).isNull();
        assertThat(legacy.unreadOnly()).isNull();
        assertThatThrownBy(() -> ToolQueryPolicy.parse(new ReadArguments("cattle.list", null, "x".repeat(81), null, null, null, null)))
                .isInstanceOf(AppException.class);
    }

    @Test void reportPeriodOrderingIsStillCheckedByTheDomainRatherThanANewModelPolicy() {
        assertThatCode(() -> ToolQueryPolicy.parse(new ReadArguments("finance.summary", null, null,
                "2026-10-02", "2026-10-01", null, null))).doesNotThrowAnyException();
        assertThatCode(() -> ToolQueryPolicy.parse(new ReadArguments("fcr.summary", ID, null,
                "2026-10-02T00:00:00", "2026-10-01T00:00:00", null, null))).doesNotThrowAnyException();
    }

    @Test void malformedReportAndOperationalArgumentsKeepTheirExistingErrorFamilies() {
        for (ReadArguments input : List.of(
                new ReadArguments("finance.summary", null, null, "2026-02-30", "2026-03-01", null, null),
                new ReadArguments("work.get", ID, "forged", null, null, null, null),
                new ReadArguments("care.schedule.list", ID, null, null, null, null, null),
                new ReadArguments("cattle.delete", ID, null, null, null, null, null))) {
            assertThatThrownBy(() -> ToolQueryPolicy.parse(input)).isInstanceOfSatisfying(AppException.class,
                    failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
        }
    }

    @Test void readCatalogueNeverTreatsMutationsOrGenericReflectionAsReads() {
        for (String tool : List.of("cattle.history", "finance.summary", "fcr.summary", "notifications.list", "barn.list", "work.availability"))
            assertThat(ToolQueryPolicy.supports(tool)).as(tool).isTrue();
        for (String tool : List.of("cattle.delete", "expense.create", "proposal.execute", "getClass", "work.get "))
            assertThat(ToolQueryPolicy.supports(tool)).as(tool).isFalse();
        assertThat(ToolQueryPolicy.supports(null)).isFalse();
    }

    @Test void animalScopedToolsAcceptCattleCodeAndEnforceSingleIdentifierAndValidationRules() {
        for (String tool : List.of("cattle.get", "cattle.growth", "cattle.history", "vaccination.record.list")) {
            ToolQuery parsed = ToolQueryPolicy.parse(new ReadArguments(tool, null, null, null, null, null, null, "  SC-001  "));
            assertThat(parsed.resourceId()).isNull();
            assertThat(parsed.cattleCode()).isEqualTo("SC-001");
            assertThat(parsed.arguments().cattleCode()).isEqualTo("SC-001");
        }
        ToolQuery growthByCode = ToolQueryPolicy.parse(new ReadArguments("growth.report", null, null, "2026-09-01", "2026-10-01", null, null, "  SC-001  "));
        assertThat(growthByCode.cattleCode()).isEqualTo("SC-001");
        assertThat(growthByCode.arguments().cattleCode()).isEqualTo("SC-001");
        assertThatCode(() -> ToolQueryPolicy.parse(new ReadArguments("vaccination.record.list", null, null, null, null, null, null, null)))
                .doesNotThrowAnyException();
        assertThatCode(() -> ToolQueryPolicy.parse(new ReadArguments("growth.report", null, null, "2026-09-01", "2026-10-01", null, null, null)))
                .doesNotThrowAnyException();

        for (String tool : List.of("cattle.get", "cattle.growth", "cattle.history", "vaccination.record.list", "growth.report")) {
            assertThatThrownBy(() -> ToolQueryPolicy.parse(new ReadArguments(tool, ID, null, "2026-09-01", "2026-10-01", null, null, "SC-001")))
                    .isInstanceOfSatisfying(AppException.class, failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
        }
        for (String requiredTool : List.of("cattle.get", "cattle.growth", "cattle.history")) {
            assertThatThrownBy(() -> ToolQueryPolicy.parse(new ReadArguments(requiredTool, null, null, null, null, null, null, null)))
                    .isInstanceOfSatisfying(AppException.class, failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
        }
        for (String nonAnimalTool : List.of("care.record.list", "cattle.list", "work.get")) {
            assertThatThrownBy(() -> ToolQueryPolicy.parse(new ReadArguments(nonAnimalTool, null, null, null, null, null, null, "SC-001")))
                    .isInstanceOfSatisfying(AppException.class, failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
        }
        assertThatThrownBy(() -> ToolQueryPolicy.parse(new ReadArguments("barn.get", null, null, null, null, null, null, "SC-001")))
                .isInstanceOf(AppException.class);
        for (String badCode : List.of("", "   ", "A".repeat(65), "SC-01\n", "SC-01\r", "SC-01\u0000")) {
            assertThatThrownBy(() -> ToolQueryPolicy.parse(new ReadArguments("cattle.get", null, null, null, null, null, null, badCode)))
                    .isInstanceOfSatisfying(AppException.class, failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
        }
    }
}
