package com.smartcattle.core_service.domain.agent.planning;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class RecentContextTest {
    @Test
    void aCrowdedPromptKeepsTheLatestQuestionAndItsChronologicalOrder() {
        String input = AgentModelPrompts.withHistory("x".repeat(1250),
                List.of("a".repeat(300), "b".repeat(300), "c".repeat(300), "Còn chuồng B?"));
        assertThat(input).containsSubsequence("c".repeat(300), "Còn chuồng B?", "Current request:");
        assertThat(input.length()).isLessThanOrEqualTo(2000);
    }
}
