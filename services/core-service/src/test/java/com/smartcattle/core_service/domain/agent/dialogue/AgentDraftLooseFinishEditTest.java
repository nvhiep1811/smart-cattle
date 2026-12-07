package com.smartcattle.core_service.domain.agent.dialogue;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class AgentDraftLooseFinishEditTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 7, 10, 0);

    private static List<LocalTime> timesAfterEdit(String first, String edit) {
        var context = new AgentDraftContext(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), true, false, NOW, ZONE, 1L, 2,
                "OPEN", List.of(new AgentDraftContext.TurnEntry(first, NOW.minusMinutes(1), ZONE.getId())), List.of(), edit,
                List.of(), List.of(), List.of(), List.of(), List.of());
        var timeline = context.resolveWorkTemporalTimeline();
        assertFalse(timeline.ambiguousOrContradictory(), edit);
        return timeline.times().stream().map(m -> m.time()).toList();
    }

    @Test
    void aFreeWordedChangeOfThePlannedFinishReplacesOnlyThatTime() {
        String first = "Giao giùm tui cho Trần Thị B việc thay nước uống, ngày kia bắt đầu 5 giờ sáng, dự kiến xong 6 giờ, hạn chót 8 giờ.";
        var expected = List.of(LocalTime.of(5, 0), LocalTime.of(6, 45), LocalTime.of(8, 0));
        assertEquals(expected, timesAfterEdit(first, "Thôi tui đổi ý rồi, cho dự kiến xong là 6 giờ 45 sáng nghen, con sửa lại giùm tui."));
        assertEquals(expected, timesAfterEdit(first, "à khoan đổi giờ dự kiến xong thành sáu giờ bốn lăm sáng nha sửa lại giùm"));
        assertEquals(expected, timesAfterEdit(first, "ờ đổi ý rồi giờ dự kiến xong là 6h45 sáng nha"));
    }
}
