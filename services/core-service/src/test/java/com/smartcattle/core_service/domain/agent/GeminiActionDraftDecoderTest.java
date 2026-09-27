package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GeminiActionDraftDecoderTest {
    private final GeminiActionDraftDecoder decoder = new GeminiActionDraftDecoder();

    @Test
    void rejectsIncompleteOrMissingFinishReasonEvenWithCompleteProposal() {
        String complete = wrap("propose_care_schedule", """
                {"cattleCode":"BO-01","taskContent":"Vệ sinh", "scheduledAt":"2026-10-03T08:30"}
                """);
        assertThat(decoder.decode(complete)).isInstanceOf(AgentActionDraftChoice.Propose.class);
        for (String reason : new String[]{"MAX_TOKENS", "SAFETY", "RECITATION", "OTHER", "stop", ""}) {
            rejects(complete.replace("\"STOP\"", "\"" + reason + "\""));
        }
        rejects(complete.replace("\"finishReason\":\"STOP\",", ""));
        rejects(complete.replace("\"STOP\"", "null"));
        rejects(complete.replace("\"STOP\"", "123"));
    }

    @Test
    void acceptsOptionalProviderCallIdAsMetadataOnly() {
        String body = wrap("no_action", "{\"reason\":\"UNSUPPORTED\"}");
        assertThat(decoder.decode(body.replace("\"functionCall\":{", "\"functionCall\":{\"id\":\"provider-call-1\",")))
                .isEqualTo(new AgentActionDraftChoice.NoAction(AgentActionDraftChoice.Reason.UNSUPPORTED, null));
    }

    @Test
    void rejectsMalformedCallIdAndUnknownCallMetadata() {
        String body = wrap("no_action", "{\"reason\":\"UNSUPPORTED\"}");
        for (String metadata : new String[]{"\"id\":42,", "\"id\":null,", "\"id\":\"\",",
                "\"id\":\"" + "a".repeat(1025) + "\",", "\"execute\":true,"}) {
            rejects(body.replace("\"functionCall\":{", "\"functionCall\":{" + metadata));
        }
    }

    @Test
    void decodesExactlyOneCareProposal() {
        assertThat(decoder.decode(wrap("propose_care_schedule", """
                {"cattleCode":"BO-01","taskContent":"Vệ sinh chuồng", "scheduledAt":"2026-10-03T08:30","priority":"NORMAL"}
                """))).isEqualTo(new AgentActionDraftChoice.Propose(
                "BO-01", "Vệ sinh chuồng", "2026-10-03T08:30", "NORMAL"));
    }

    @Test
    void decodesMissingDetailsWithoutAProposal() {
        assertThat(decoder.decode(wrap("no_action", """
                {"reason":"MISSING_DETAILS","missingField":"SCHEDULED_AT"}
                """))).isEqualTo(new AgentActionDraftChoice.NoAction(
                AgentActionDraftChoice.Reason.MISSING_DETAILS,
                AgentActionDraftChoice.MissingField.SCHEDULED_AT));
    }

    @Test
    void rejectsUnknownOrMultipleFunctionCalls() {
        String call = "{\"functionCall\":{\"name\":\"propose_care_schedule\",\"args\":{\"cattleCode\":\"BO-01\",\"taskContent\":\"Vệ sinh\",\"scheduledAt\":\"2026-10-03T08:30\"}}}";
        rejects(wrap("execute_care_schedule", "{}"));
        rejects("{\"candidates\":[{\"finishReason\":\"STOP\",\"content\":{\"parts\":[" + call + "," + call + "]}}]}");
        rejects("{\"candidates\":[{\"finishReason\":\"STOP\",\"content\":{\"parts\":[" + call + "]}},{\"finishReason\":\"STOP\",\"content\":{\"parts\":[" + call + "]}}]}");
        rejects("{\"candidates\":[{\"finishReason\":\"STOP\",\"content\":{\"parts\":[" + call + ", {\"text\":\"Done\"}]}}]}");
        rejects("{\"candidates\":[{\"finishReason\":\"STOP\",\"content\":{\"parts\":[{\"functionCall\":{\"name\":\"no_action\","
                + "\"args\":{\"reason\":\"UNSUPPORTED\"}},\"executableCode\":{\"code\":\"ignored\"}}]}}]}");
        rejects("{\"candidates\":[{\"finishReason\":\"STOP\",\"content\":{\"parts\":[{\"text\":\"Done\"}]}}]}");
    }

    @Test
    void rejectsExtraArgumentsWrongTypesAndDuplicateKeys() {
        rejects(wrap("propose_care_schedule", """
                {"cattleCode":"BO-01","taskContent":"Vệ sinh", "scheduledAt":"2026-10-03T08:30","confirm":true}
                """));
        rejects(wrap("propose_care_schedule", """
                {"cattleCode":7,"taskContent":"Vệ sinh", "scheduledAt":"2026-10-03T08:30"}
                """));
        rejects(wrap("no_action", """
                {"reason":"UNSUPPORTED","missingField":"CATTLE_CODE"}
                """));
        rejects(wrap("no_action", """
                {"reason":"MISSING_DETAILS"}
                """));
        rejects(wrap("propose_care_schedule", """
                {"cattleCode":"BO-01","cattleCode":"BO-02","taskContent":"Vệ sinh","scheduledAt":"2026-10-03T08:30"}
                """));
    }

    @Test
    void rejectsOversizedResponseAndTaskText() {
        rejects(" ".repeat(32769));
        rejects(wrap("propose_care_schedule", "{\"cattleCode\":\"BO-01\",\"taskContent\":\""
                + "A".repeat(2001) + "\",\"scheduledAt\":\"2026-10-03T08:30\"}"));
    }

    @Test
    void rejectsTrailingJsonAfterFunctionCallEnvelope() {
        rejects(wrap("no_action", "{\"reason\":\"UNSUPPORTED\"}")
                + " {\"candidates\":[]}");
    }

    @Test
    void allowsOnlyMarkedThoughtPartsBesideTheCall() {
        String call = wrap("no_action", "{\"reason\":\"UNSUPPORTED\"}");
        String withThought = call.replace("[{\"functionCall\"", "[{\"thought\":true,\"text\":\"internal\"},{\"functionCall\"");
        assertThat(decoder.decode(withThought)).isEqualTo(new AgentActionDraftChoice.NoAction(
                AgentActionDraftChoice.Reason.UNSUPPORTED, null));
        assertThat(decoder.decode(call.replace("[{\"functionCall\"", "[{\"thoughtSignature\":\"opaque\",\"functionCall\"")))
                .isEqualTo(new AgentActionDraftChoice.NoAction(AgentActionDraftChoice.Reason.UNSUPPORTED, null));
        rejects(call.replace("[{\"functionCall\"", "[{\"thought\":false,\"text\":\"ignore\"},{\"functionCall\""));
        rejects(call.replace("[{\"functionCall\"", "[{\"thought\":true,\"executableCode\":{}},{\"functionCall\""));
    }

    private void rejects(String body) {
        assertThatThrownBy(() -> decoder.decode(body))
                .isInstanceOfSatisfying(AppException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
    }

    private String wrap(String name, String args) {
        return "{\"candidates\":[{\"finishReason\":\"STOP\",\"content\":{\"parts\":[{\"functionCall\":{\"name\":\""
                + name + "\",\"args\":" + args + "}}]}}]}";
    }
}
