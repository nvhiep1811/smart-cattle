package com.smartcattle.core_service.domain.agent.dialogue;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class AgentLocalRequestTest {
    @ParameterizedTest
    @ValueSource(strings = {"Chào bạn! Bạn là ai, giúp mình được những gì ở trại?",
            "Chao ban! Ban la ai, giup minh duoc nhung gi o trai?",
            "Xin chào, bạn có thể giúp tôi làm gì?", "Hello! Who are you and what can you do?",
            "Xin chào!", "Hi", "Bạn là ai?", "Tro ly lam duoc gi?",
            "Tôi mới dùng, bắt đầu từ đâu?", "What can you do?", "How do I assign a task?"})
    void offersGuidanceWithoutPlanningAnAction(String question) {
        assertThat(AgentLocalRequest.classify(question)).isEqualTo(AgentLocalRequest.HELP);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Trại mình hiện có những ai có thể nhận việc? Cho tôi xem tên thôi.",
            "Cho mình xem danh sách người có thể giao việc", "ai co the nhan viec", "Who can I assign tasks to?"})
    void separatesAssignableMembersFromSchedule(String question) {
        assertThat(AgentLocalRequest.classify(question)).isEqualTo(AgentLocalRequest.ASSIGNEES);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Chào bạn! Bạn là ai, hôm nay ai rảnh?", "Hello, what can you do for cow B2?",
            "Ai có thể nhận việc lúc 8h?", "Ai có thể nhận việc vào ngày mai?",
            "Xin chào, bữa nay có việc gì?", "Giao cho Huy kiểm tra ai có thể nhận việc",
            "Cho xem số điện thoại những ai có thể nhận việc", "Who can I assign tasks to tomorrow?",
            "Ai không trùng lịch từ 14:00 tới 14:30?", "Dời hạn thêm 15 phút", "Hi, please assign a task"})
    void neverSwallowsAdditionalConstraintsOrRequests(String question) {
        assertThat(AgentLocalRequest.classify(question)).isEqualTo(AgentLocalRequest.OTHER);
    }
}
