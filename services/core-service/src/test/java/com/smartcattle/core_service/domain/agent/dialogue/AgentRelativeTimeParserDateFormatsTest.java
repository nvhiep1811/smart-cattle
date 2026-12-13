package com.smartcattle.core_service.domain.agent.dialogue;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentRelativeTimeParserDateFormatsTest {
    private static final LocalDateTime ANCHOR = LocalDateTime.of(2026, 12, 6, 23, 40);
    private static final LocalDate DEC_8 = LocalDate.of(2026, 12, 8);

    @ParameterizedTest
    @ValueSource(strings = {"8/12 lúc 08:30", "08/12 8h30", "8/12, bắt đầu 8:30",
            "08:30 ngày 8/12", "8/12 at 8:30", "8/12 từ 08:30 đến 09:00"})
    void clockAnchorsShortCalendarDate(String text) {
        var parsed = AgentRelativeTimeParser.parse(text, ANCHOR);
        assertFalse(parsed.ambiguous(), text);
        assertEquals(1, parsed.dates().size());
        assertEquals(DEC_8, parsed.dates().getFirst().date());
        assertEquals(LocalTime.of(8, 30), parsed.times().getFirst().time());
    }

    @ParameterizedTest
    @ValueSource(strings = {"8/12 lúc 3:30 chiều", "8/12/2026 lúc 3:30 chiều", "2026-12-08 3:30 pm",
            "on 8/12 at 3:30 pm", "8/12/2026 3:30 pm"})
    void aCalendarDateCannotSwallowAnAfternoonMarker(String text) {
        var parsed = AgentRelativeTimeParser.parse(text, ANCHOR);
        assertFalse(parsed.ambiguous() || parsed.contradiction(), text);
        assertEquals(LocalTime.of(15, 30), parsed.times().getFirst().time(), text);
        assertEquals(DEC_8, parsed.dates().getFirst().date(), text);
    }

    @ParameterizedTest
    @ValueSource(strings = {"cho ăn 1/2 kg lúc 08:30", "1/2 bag at 08:30", "on 1/2 kg at 08:00", "1/2", "31/02 lúc 08:30",
            "mã B-14/12 lúc 08:30", "14/12/26 lúc 08:30", "14/12 lúc 25:80"})
    void noDateFromQuantityCodeOrMalformedInput(String text) {
        assertTrue(AgentRelativeTimeParser.parse(text, ANCHOR).dates().isEmpty(), text);
    }

    @Test
    void aForeignOffsetCannotSupplyLocalClocksOrPickThePreviousDate() {
        for (String input : List.of("14/12 08:30+07:00", "2026-12-14 08:30-07:00",
                "2026-12-14T08:30Z", "14/12 08:30 UTC")) {
            var parsed = AgentRelativeTimeParser.parse(input, ANCHOR);
            assertTrue(parsed.ambiguous(), input);
            assertTrue(parsed.times().isEmpty(), input);
        }
    }

    @Test
    void resolvesAcrossNewYearWithoutRollingYesterdayForwardAYear() {
        assertEquals(LocalDate.of(2027, 1, 1), AgentRelativeTimeParser.parse("1/1 lúc 08:30", ANCHOR)
                .dates().getFirst().date());
        assertEquals(LocalDate.of(2026, 12, 5), AgentRelativeTimeParser.parse("5/12 lúc 08:30", ANCHOR)
                .dates().getFirst().date());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "ngày 2026-12-08", "ngày 2026-12-8", "ngày 2026/12/8", "ngày 2026/12/08",
            "ngày 08/12/2026", "ngày 8/12/2026", "ngày 8-12-2026", "ngày 08-12-2026", "ngày 8.12.2026",
            "ngày 8 tháng 12 năm 2026", "8 tháng 12 năm 2026", "ngày 8/12/2026."})
    void everydayWaysOfWritingTheSameDateAreGroundedToTheSameDay(String text) {
        var parsed = AgentRelativeTimeParser.parse("lúc 8:30 " + text, ANCHOR);
        assertFalse(parsed.ambiguous(), text);
        assertEquals(1, parsed.dates().size(), text);
        assertEquals(DEC_8, parsed.dates().getFirst().date(), text);
        assertEquals(LocalTime.of(8, 30), parsed.times().getFirst().time(), text);
    }

    @ParameterizedTest
    @ValueSource(strings = {"8/12/2026 8:30", "2026-12-8 8:30", "8-12-2026 lúc 8:30", "2026/12/8T08:30"})
    void dateAndTimeWrittenTogetherPairUpInAnyOfThoseFormats(String text) {
        var parsed = AgentRelativeTimeParser.parse(text, ANCHOR);
        assertFalse(parsed.ambiguous(), text);
        assertEquals(1, parsed.dateTimes().size(), text);
        assertEquals(LocalDateTime.of(2026, 12, 8, 8, 30), parsed.dateTimes().getFirst().dateTime(), text);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ngày 31/02/2026", "ngày 13/13/2026", "ngày 2026-13-01", "ngày 2026-02-30",
            "ngày 0/12/2026", "ngày 32 tháng 12 năm 2026"})
    void impossibleDatesAreFlaggedAmbiguousInsteadOfGuessed(String text) {
        var parsed = AgentRelativeTimeParser.parse("lúc 8:30 " + text, ANCHOR);
        assertTrue(parsed.ambiguous(), text);
        assertTrue(parsed.dates().isEmpty(), text);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ngày 8/12", "ngày 8 tháng 12", "ngày 08/12", "Ngày 8 / 12"})
    void aDayAndMonthAfterTheWordNgayMeansTheClosestOccurrence(String text) {
        var parsed = AgentRelativeTimeParser.parse("lúc 8:30 " + text, ANCHOR);
        assertFalse(parsed.ambiguous(), text);
        assertEquals(DEC_8, parsed.dates().getFirst().date(), text);
        // Said in late December, "ngày 3/1" is the coming January, not the one eleven months ago.
        assertEquals(LocalDate.of(2027, 1, 3), AgentRelativeTimeParser.parse("ngày 3/1", ANCHOR).dates().getFirst().date());
    }

    @Test
    void aBareFractionLikeDateOrAnImpossibleDayMonthStillNeedsClarification() {
        assertTrue(AgentRelativeTimeParser.parse("cho ăn 1/2 ký lúc 8:30", ANCHOR).dates().isEmpty());
        assertTrue(AgentRelativeTimeParser.parse("lúc 8:30 ngày 8", ANCHOR).ambiguous());
        assertTrue(AgentRelativeTimeParser.parse("lúc 8:30 ngày 31/02", ANCHOR).dates().isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"7h30 sáng mai", "7:30 sáng mai", "7 giờ 30 sáng mai", "mai 7h30 sáng", "sáng mai 7h30", "7h30 sáng ngày mai"})
    void anHourWrittenBeforeItsRelativeDayKeepsBothTheClockAndTheDate(String text) {
        var parsed = AgentRelativeTimeParser.parse("cho ăn " + text + ", 30 phút", ANCHOR);
        assertFalse(parsed.ambiguous(), text);
        assertEquals(LocalDate.of(2026, 12, 7), parsed.dates().getFirst().date(), text);
        assertEquals(1, parsed.times().size(), text);
        assertEquals(LocalTime.of(7, 30), parsed.times().getFirst().time(), text);
    }

    @Test
    void anAfternoonHourBeforeYesterdayIsStillPm() {
        var parsed = AgentRelativeTimeParser.parse("cân bò 4 giờ chiều hôm qua", ANCHOR);
        assertEquals(LocalDate.of(2026, 12, 5), parsed.dates().getFirst().date());
        assertEquals(LocalTime.of(16, 0), parsed.times().getFirst().time());
    }

    @Test
    void aLaterTimeWithoutADayPartStaysInTheAfternoonOfAnEarlierAfternoonTime() {
        var parsed = AgentRelativeTimeParser.parse("bắt đầu 2h30 chiều, dự kiến xong 3h30, hạn chót 5h30 chiều", ANCHOR);
        assertEquals(java.util.List.of(LocalTime.of(14, 30), LocalTime.of(15, 30), LocalTime.of(17, 30)),
                parsed.times().stream().map(m -> m.time()).toList());
        // Morning times and an hour that is already later are left alone.
        var morning = AgentRelativeTimeParser.parse("bắt đầu 5h sáng, xong 6h", ANCHOR);
        assertEquals(java.util.List.of(LocalTime.of(5, 0), LocalTime.of(6, 0)), morning.times().stream().map(m -> m.time()).toList());
    }
}
