package com.smartcattle.core_service.domain.operations.work;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class WorkTaskTitlesTest {
    @Test
    void aMoveIsNamedByItsCowsAndTheBarnsShortName() {
        assertThat(WorkTaskTitles.move(List.of("SC-26004"), "Chuồng B - Bò tơ")).isEqualTo("Chuyển SC-26004 sang Chuồng B");
        assertThat(WorkTaskTitles.move(List.of("SC-1", "SC-2"), "Chuồng cách ly")).isEqualTo("Chuyển SC-1, SC-2 sang Chuồng cách ly");
        assertThat(WorkTaskTitles.move(List.of("SC-1", "SC-2", "SC-3", "SC-4"), "B")).isEqualTo("Chuyển SC-1, SC-2 +2 sang B");
    }

    @Test
    void itsNoteSaysWhereFromThenWhy() {
        assertThat(WorkTaskTitles.from(List.of("Chuồng cách ly"), "Khỏi bệnh")).isEqualTo("Từ Chuồng cách ly · Khỏi bệnh");
        assertThat(WorkTaskTitles.from(List.of("Chuồng A - Bò vỗ béo", "Chuồng A - Bò vỗ béo"), null)).isEqualTo("Từ Chuồng A");
        assertThat(WorkTaskTitles.from(List.of(), "Phân đàn")).isEqualTo("Phân đàn");
    }
}
