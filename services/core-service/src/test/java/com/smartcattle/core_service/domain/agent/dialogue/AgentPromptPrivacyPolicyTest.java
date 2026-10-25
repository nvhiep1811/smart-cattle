package com.smartcattle.core_service.domain.agent.dialogue;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentPromptPrivacyPolicyTest {

    @Test
    void numericUuidInResourceRequestIsNotMistakenForCardNumber() {
        assertFalse(AgentPromptPrivacyPolicy.containsSensitiveData(
                "feeding get 86505374-5663-4019-b4f2-2bca99dc889a"));
    }

    @Test
    void cardNumberIsStillRejectedAlongsideResourceUuid() {
        assertTrue(AgentPromptPrivacyPolicy.containsSensitiveData(
                "feeding get 86505374-5663-4019-b4f2-2bca99dc889a; card 4111 1111 1111 1111"));
    }

    @Test
    void credentialIsStillRejectedWhenValueLooksLikeUuid() {
        assertTrue(AgentPromptPrivacyPolicy.containsSensitiveData(
                "token=86505374-5663-4019-b4f2-2bca99dc889a"));
    }

    @Test
    void explicitCardFieldIsRejectedEvenWhenDigitsLookLikeUuid() {
        assertTrue(AgentPromptPrivacyPolicy.containsSensitiveData(
                "card: 41111111-1111-1111-1111-111111111111"));
    }
}
