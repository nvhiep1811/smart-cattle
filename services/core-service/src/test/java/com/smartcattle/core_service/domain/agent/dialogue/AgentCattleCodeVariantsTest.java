package com.smartcattle.core_service.domain.agent.dialogue;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentCattleCodeVariantsTest {
    private static final List<String> CODES = List.of("BO-002", "BO-010", "SC-7");

    @ParameterizedTest
    @ValueSource(strings = {"bo002", "bo 002", "BO 2", "bo-2", "Bo_002", "BO002", "bo - 002"})
    void everydayTagSpellingsReachTheFarmCode(String typed) {
        assertTrue(AgentCattleCodeVariants.variants("vệ sinh " + typed + " lúc 9h").contains("BO-002"), typed);
        assertEquals("vệ sinh BO-002 lúc 9h", AgentCattleCodeVariants.canonicalize("vệ sinh " + typed + " lúc 9h", CODES), typed);
    }

    @Test
    void anUnknownOrAmbiguousTagIsLeftAsTyped() {
        assertEquals("vệ sinh bo 3", AgentCattleCodeVariants.canonicalize("vệ sinh bo 3", CODES));
        // Two codes with the same letters and number cannot be told apart, so nothing is rewritten.
        assertEquals("bo 2", AgentCattleCodeVariants.canonicalize("bo 2", List.of("BO-002", "BO-02")));
        assertEquals("sc7", AgentCattleCodeVariants.canonicalize("sc7", List.of()));
    }

    @Test
    void timesNumbersAndUnitsAreNotMistakenForTags() {
        String text = "cho ăn 6h30 ngày 8/12 ký 245 phút 30";
        assertEquals(text, AgentCattleCodeVariants.canonicalize(text, CODES));
    }
}
