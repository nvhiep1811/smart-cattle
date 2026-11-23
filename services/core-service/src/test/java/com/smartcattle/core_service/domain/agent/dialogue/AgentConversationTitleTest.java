package com.smartcattle.core_service.domain.agent.dialogue;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class AgentConversationTitleTest {
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "\n\t", "\u200B", "api_key=do-not-copy", "api_\u200Bkey=do-not-copy"})
    void unusablePromptsLeaveTitleUnsetRatherThanPersistingADisplayLabel(String prompt) {
        assertThat(AgentConversationTitle.fromPrompt(prompt)).isNull();
    }
}
