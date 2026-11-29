package com.smartcattle.core_service.domain.agent.planning;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AgentFriendlyDraftPromptTest {
    @Test void draftingUsesGroundedNamesAndTimesWithoutAskingPeopleForInternalIds() {
        var request = AgentModelPrompts.draft("Cho chuồng A ăn 2,5 kg cỏ khô lúc 8 giờ sáng thứ Hai, trong 30 phút.");
        assertThat(request.system())
                .contains("never ask the user for a UUID", "uniquely resolved server hints", "ask for the name or code")
                .doesNotContain("only gives a cattle code or barn name instead of a UUID",
                        "uses relative/future/uncertain dates");
    }
}
