package com.smartcattle.core_service.domain.agent.dialogue;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentRelativeTimeParserTest {

    private static final LocalDateTime ANCHOR = LocalDateTime.of(2026, 11, 14, 10, 15);

    @Test
    void pairsSingleDigitHoursWithTheirDatesAndPreservesFinishAndDeadlineCues() {
        var parsed = AgentRelativeTimeParser.parse(
                "Bắt đầu 2026-12-04 5:00, hạn 2026-12-04 5:45, bận đến ngày 04/12/2026 lúc 6:45:00", ANCHOR);

        assertEquals(3, parsed.dateTimes().size());
        assertEquals(LocalDateTime.of(2026, 12, 4, 5, 0), parsed.dateTimes().get(0).dateTime());
        assertEquals(LocalDateTime.of(2026, 12, 4, 5, 45), parsed.dateTimes().get(1).dateTime());
        assertFalse(parsed.dateTimes().get(1).finishCue());
        assertEquals(LocalDateTime.of(2026, 12, 4, 6, 45), parsed.dateTimes().get(2).dateTime());
        assertTrue(parsed.dateTimes().get(2).finishCue());
        assertTrue(parsed.times().get(2).hasSeconds());
    }

    @Test
    void doesNotRecognizeInvalidOrOffsetSingleDigitHoursAsLocalDateTimes() {
        assertTrue(AgentRelativeTimeParser.parse("bận đến 2026-12-04 5:60", ANCHOR).dateTimes().isEmpty());
        assertTrue(AgentRelativeTimeParser.parse("bận đến 2026-12-04T5:45+07:00", ANCHOR).dateTimes().isEmpty());
    }

    @Test
    void parsesVietnameseRelativeDatesAndClockFormatsAnchoredToClock() {
        var today = AgentRelativeTimeParser.parse("cho bò ăn hôm nay lúc 14:30", ANCHOR);
        assertFalse(today.ambiguous());
        assertFalse(today.contradiction());
        assertEquals(LocalDate.of(2026, 11, 14), today.dates().getFirst().date());
        assertEquals(LocalTime.of(14, 30), today.times().getFirst().time());

        var tomorrowShort = AgentRelativeTimeParser.parse("kiểm tra chuồng ngày mai 7h30", ANCHOR);
        assertFalse(tomorrowShort.ambiguous());
        assertFalse(tomorrowShort.contradiction());
        assertEquals(LocalDate.of(2026, 11, 15), tomorrowShort.dates().getFirst().date());
        assertEquals(LocalTime.of(7, 30), tomorrowShort.times().getFirst().time());

        var afternoon = AgentRelativeTimeParser.parse("vệ sinh chuồng ngày mốt lúc 2h30 chiều", ANCHOR);
        assertFalse(afternoon.ambiguous());
        assertFalse(afternoon.contradiction());
        assertEquals(LocalDate.of(2026, 11, 16), afternoon.dates().getFirst().date());
        assertEquals(LocalTime.of(14, 30), afternoon.times().getFirst().time());

        var yesterday = AgentRelativeTimeParser.parse("ghi nhận cân bò hôm qua lúc 8 giờ sáng", ANCHOR);
        assertFalse(yesterday.ambiguous());
        assertEquals(LocalDate.of(2026, 11, 13), yesterday.dates().getFirst().date());
        assertEquals(LocalTime.of(8, 0), yesterday.times().getFirst().time());

        var twoDaysAgo = AgentRelativeTimeParser.parse("ghi nhận chăm sóc hôm kia 20:05", ANCHOR);
        assertFalse(twoDaysAgo.ambiguous());
        assertEquals(LocalDate.of(2026, 11, 12), twoDaysAgo.dates().getFirst().date());
        assertEquals(LocalTime.of(20, 5), twoDaysAgo.times().getFirst().time());
    }

    @Test
    void parsesEnglishRelativeDatesAndMeridiemFormats() {
        var tomorrow = AgentRelativeTimeParser.parse("clean barn tomorrow at 8am", ANCHOR);
        assertFalse(tomorrow.ambiguous());
        assertFalse(tomorrow.contradiction());
        assertEquals(LocalDate.of(2026, 11, 15), tomorrow.dates().getFirst().date());
        assertEquals(LocalTime.of(8, 0), tomorrow.times().getFirst().time());

        var pmAfternoon = AgentRelativeTimeParser.parse("inspect barn tomorrow afternoon at 2:30pm", ANCHOR);
        assertFalse(pmAfternoon.ambiguous());
        assertFalse(pmAfternoon.contradiction());
        assertEquals(LocalDate.of(2026, 11, 15), pmAfternoon.dates().getFirst().date());
        assertEquals(LocalTime.of(14, 30), pmAfternoon.times().getFirst().time());

        var dayAfterTomorrow = AgentRelativeTimeParser.parse("care cow the day after tomorrow 09:00", ANCHOR);
        assertFalse(dayAfterTomorrow.ambiguous());
        assertEquals(LocalDate.of(2026, 11, 16), dayAfterTomorrow.dates().getFirst().date());
        assertEquals(LocalTime.of(9, 0), dayAfterTomorrow.times().getFirst().time());
    }

    @Test
    void flagsAmbiguousRelativeDatesPartialDatesAndStandaloneWeekdays() {
        assertTrue(AgentRelativeTimeParser.parse("kiểm tra chuồng tuần sau lúc 08:30", ANCHOR).ambiguous());
        assertTrue(AgentRelativeTimeParser.parse("clean barn next week at 08:30", ANCHOR).ambiguous());
        // A day and month after "ngày" now means the occurrence closest to today (the proposal is still confirmed by the user).
        assertFalse(AgentRelativeTimeParser.parse("vệ sinh chuồng ngày 03/10 lúc 08:30", ANCHOR).ambiguous());
        assertEquals(LocalDate.of(2026, 10, 3), AgentRelativeTimeParser.parse("vệ sinh chuồng ngày 03/10 lúc 08:30", ANCHOR).dates().getFirst().date());
        assertEquals(LocalDate.of(2026, 11, 15), AgentRelativeTimeParser.parse("vệ sinh chuồng ngày 15 tháng 11 lúc 08:30", ANCHOR).dates().getFirst().date());
        assertTrue(AgentRelativeTimeParser.parse("vệ sinh chuồng ngày 15 lúc 08:30", ANCHOR).ambiguous());
        assertTrue(AgentRelativeTimeParser.parse("kiểm tra thứ 6 lúc 08:30", ANCHOR).ambiguous());
        assertTrue(AgentRelativeTimeParser.parse("clean barn on Friday at 08:30", ANCHOR).ambiguous());
        assertTrue(AgentRelativeTimeParser.parse("clean barn later", ANCHOR).ambiguous());

        var weekdayWithDate = AgentRelativeTimeParser.parse("kiểm tra thứ 6 ngày 20/11/2026 lúc 08:30", ANCHOR);
        assertFalse(weekdayWithDate.ambiguous());
        assertEquals(LocalDate.of(2026, 11, 20), weekdayWithDate.dates().getFirst().date());
    }

    @Test
    void detectsDayPartConflictsAndRequiresExplicitClockHourForDayParts() {
        var morningOnly = AgentRelativeTimeParser.parse("vệ sinh chuồng sáng mai", ANCHOR);
        assertFalse(morningOnly.ambiguous());
        assertEquals(LocalDate.of(2026, 11, 15), morningOnly.dates().getFirst().date());
        assertTrue(morningOnly.times().isEmpty());

        assertTrue(AgentRelativeTimeParser.parse("vệ sinh chuồng chiều mai lúc 08:30", ANCHOR).contradiction());
        assertTrue(AgentRelativeTimeParser.parse("clean barn tomorrow morning at 20:00", ANCHOR).contradiction());
        assertTrue(AgentRelativeTimeParser.parse("vệ sinh chuồng tối mai lúc 09:00", ANCHOR).contradiction());
    }

    @Test
    void stripsDateAndTimeMentionsWithoutEatingDomainQuantitiesOrDuration() {
        String stripped = AgentRelativeTimeParser.stripDateTimeMentions(
                "tạo lịch cho ăn ngày mai lúc 8 giờ sáng với 50.5 kg cám trong 30 phút", ANCHOR);
        assertTrue(stripped.contains("50.5 kg"));
        assertTrue(stripped.contains("30 phút"));
        assertFalse(stripped.contains("8 giờ sáng"));
        assertFalse(stripped.contains("ngày mai"));

        var utcStamped = AgentRelativeTimeParser.parse("ghi nhận cân B001 420 kg lúc 2026-11-10T08:30:00Z", ANCHOR);
        assertTrue(utcStamped.dateTimes().isEmpty());
        assertTrue(utcStamped.dates().isEmpty());
    }

    @Test
    void recognizesExplicitFinishCuesEvenAfterDeadlineLabelWithoutConfusingDeadlines() {
        var suggestionCard = AgentRelativeTimeParser.parse(
                "Giao việc Dọn máng ăn cho thành viên 21000000-0000-0000-0000-000000000002 bắt đầu 2026-11-27 07:00, hạn 2026-11-27 07:45, bận đến 2026-11-27 07:45",
                ANCHOR);
        assertEquals(3, suggestionCard.dateTimes().size());
        assertFalse(suggestionCard.dateTimes().get(1).finishCue());
        assertFalse(suggestionCard.dateTimes().get(1).rangeCue());
        assertTrue(suggestionCard.dateTimes().get(2).finishCue());

        var plannedEndIso = AgentRelativeTimeParser.parse("kết thúc dự kiến 2026-11-24 12:30", ANCHOR);
        assertEquals(1, plannedEndIso.dateTimes().size());
        assertTrue(plannedEndIso.dateTimes().getFirst().finishCue());

        var busyUntilVn = AgentRelativeTimeParser.parse("bận đến ngày 24/11/2026 lúc 12:30", ANCHOR);
        assertEquals(1, busyUntilVn.dateTimes().size());
        assertTrue(busyUntilVn.dateTimes().getFirst().finishCue());

        var deadlineOnly = AgentRelativeTimeParser.parse("hạn hoàn thành 2026-11-24 12:30", ANCHOR);
        assertEquals(1, deadlineOnly.dateTimes().size());
        assertFalse(deadlineOnly.dateTimes().getFirst().finishCue());
        assertFalse(deadlineOnly.dateTimes().getFirst().rangeCue());
    }
}
