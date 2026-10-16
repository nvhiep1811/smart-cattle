package com.smartcattle.core_service.domain.reporting;

import com.smartcattle.core_service.domain.reporting.controller.ReportQueryParser;

import com.smartcattle.core_service.common.exception.AppException;
import org.junit.jupiter.api.Test;
import org.springframework.util.LinkedMultiValueMap;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReportQueryParserTest {

    @Test
    void parsesHalfOpenDateRangeAndOptionalPagingDefaults() {
        LinkedMultiValueMap<String, String> query = new LinkedMultiValueMap<>();
        query.add("from", "2026-01-01");
        query.add("to", "2026-12-31");

        ReportQueryParser.DatePage result = ReportQueryParser.parseDatePage(query);

        assertThat(result).isEqualTo(new ReportQueryParser.DatePage(
                LocalDate.parse("2026-01-01"), LocalDate.parse("2026-12-31"), 0, 20));
    }

    @Test
    void rejectsUnknownRepeatedMalformedAndOutOfRangeParameters() {
        LinkedMultiValueMap<String, String> unknown = range();
        unknown.add("cattleId", "not-accepted-here");
        assertInvalid(unknown);

        LinkedMultiValueMap<String, String> repeated = range();
        repeated.add("from", "2026-01-02");
        assertInvalid(repeated);

        LinkedMultiValueMap<String, String> malformed = range();
        malformed.set("from", "not-a-date");
        assertInvalid(malformed);

        LinkedMultiValueMap<String, String> reversed = range();
        reversed.set("to", "2025-12-31");
        assertInvalid(reversed);

        LinkedMultiValueMap<String, String> tooLong = range();
        tooLong.set("to", "2027-01-03");
        assertInvalid(tooLong);
    }

    @Test
    void rejectsInvalidPageAndSize() {
        LinkedMultiValueMap<String, String> negativePage = range();
        negativePage.add("page", "-1");
        assertInvalid(negativePage);

        LinkedMultiValueMap<String, String> oversizedPage = range();
        oversizedPage.add("size", "51");
        assertInvalid(oversizedPage);

        LinkedMultiValueMap<String, String> malformedPage = range();
        malformedPage.add("page", "first");
        assertInvalid(malformedPage);
    }

    private LinkedMultiValueMap<String, String> range() {
        LinkedMultiValueMap<String, String> query = new LinkedMultiValueMap<>();
        query.add("from", "2026-01-01");
        query.add("to", "2026-02-01");
        return query;
    }

    private void assertInvalid(LinkedMultiValueMap<String, String> query) {
        assertThatThrownBy(() -> ReportQueryParser.parseDatePage(query))
                .isInstanceOf(AppException.class);
    }
}
