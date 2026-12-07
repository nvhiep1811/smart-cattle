package com.smartcattle.core_service.domain.agent.planning;

import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AgentFriendlyDraftPromptTest {
    @Test void onlyAnOpenDraftOffersItsExplicitFieldsForAClarificationReply() {
        List<String> prior = List.of("Lập lịch cho ăn 2,5 kg Cỏ khô.");
        var open = AgentModelPrompts.draft("Chuồng Xanh.",
                new AgentDraftPromptContext(prior, List.of(), List.of(), true));
        var completed = AgentModelPrompts.draft("Chuồng Xanh.",
                new AgentDraftPromptContext(prior, List.of(), List.of(), false));
        assertThat(open.user()).contains("Open draft user messages", prior.getFirst(), "Chuồng Xanh.");
        assertThat(completed.user()).contains("Prior user messages (context only)")
                .doesNotContain("Open draft user messages");
    }

    @Test void draftingUsesGroundedNamesAndTimesWithoutAskingPeopleForInternalIds() {
        var request = AgentModelPrompts.draft("Cho chuồng A ăn 2,5 kg cỏ khô lúc 8 giờ sáng thứ Hai, trong 30 phút.");
        assertThat(request.system())
                .contains("never ask the user for a UUID", "uniquely resolved server hints", "ask for the name or code")
                .doesNotContain("only gives a cattle code or barn name instead of a UUID",
                        "uses relative/future/uncertain dates");
    }
}
