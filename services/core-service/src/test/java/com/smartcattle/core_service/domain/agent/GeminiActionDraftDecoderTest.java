package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice;
import com.smartcattle.core_service.domain.agent.planning.GeminiActionDraftDecoder;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import org.junit.jupiter.api.Test;
import java.util.Collections;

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
    void decodesFixedWorkTaskCandidateButNeverProviderChosenToolName() {
        AgentActionDraftChoice choice = decoder.decode(wrap("propose_work_task", """
                {"title":"Kiểm tra chuồng","scheduledAt":"2026-10-03T08:30:00",
                 "dueAt":"2026-10-03T09:30:00","priority":"NORMAL"}
                """));
        assertThat(choice).isInstanceOf(AgentActionDraftChoice.ProposeTyped.class);
        var typed = (AgentActionDraftChoice.ProposeTyped) choice;
        assertThat(typed.toolName()).isEqualTo("work_task.create");
        assertThat(typed.candidate().path("title").asText()).isEqualTo("Kiểm tra chuồng");
        rejects(wrap("propose_work_task", """
                {"toolName":"payment.charge","title":"Kiểm tra chuồng",
                 "scheduledAt":"2026-10-03T08:30:00","dueAt":"2026-10-03T09:30:00"}
                """));
        rejects(wrap("propose_payment", "{}"));
    }

    @Test
    void rejectsWorkCandidateWithoutRequiredFieldsOrWithHiddenExecutionInstructions() {
        rejects(wrap("propose_work_task", "{" +
                "\"title\":\"Kiểm tra chuồng\",\"scheduledAt\":\"2026-10-03T08:30:00\"}"));
        rejects(wrap("propose_work_task", """
                {"title":"Kiểm tra chuồng","scheduledAt":"2026-10-03T08:30:00",
                 "dueAt":"2026-10-03T09:30:00","execute":true}
                """));
        rejects(wrap("propose_work_task", """
                {"title":"Kiểm tra chuồng","scheduledAt":"2026-10-03T08:30:00",
                 "dueAt":"2026-10-03T09:30:00","priority":"NORMAL","priority":"URGENT"}
                """));
    }

    @Test
    void decodesFixedFeedingScheduleButRejectsHiddenExecutionFields() {
        String args = """
                {"barnId":"22222222-2222-2222-2222-222222222222",
                 "feedTypeId":"33333333-3333-3333-3333-333333333333",
                 "plannedQuantity":5.5,"scheduledTime":"08:30","startDate":"2026-10-03",
                 "endDate":"2026-10-03","frequency":"ONCE"}
                """;
        var choice = decoder.decode(wrap("propose_feeding_schedule", args));
        assertThat(choice).isInstanceOf(AgentActionDraftChoice.ProposeTyped.class);
        assertThat(((AgentActionDraftChoice.ProposeTyped) choice).toolName()).isEqualTo("feeding_schedule.create");
        rejects(wrap("propose_feeding_schedule", args.replace("\"frequency\":\"ONCE\"",
                "\"frequency\":\"ONCE\",\"execute\":true")));
        rejects(wrap("propose_feeding_schedule", args.replace("\"plannedQuantity\":5.5,", "")));
    }

    @Test
    void vaccinationCandidateRequiresExplicitCattleAndRejectsFarmWideScope() {
        String args = """
                {"targetScope":"CATTLE","cattleIds":["22222222-2222-2222-2222-222222222222"],
                 "vaccineName":"VaxA","preventedDisease":"LSD","plannedDosage":"2 ml",
                 "scheduledDate":"2026-10-03"}
                """;
        var choice = decoder.decode(wrap("propose_vaccination_schedule", args));
        assertThat(choice).isInstanceOf(AgentActionDraftChoice.ProposeTyped.class);
        assertThat(((AgentActionDraftChoice.ProposeTyped) choice).toolName())
                .isEqualTo("vaccination_schedule.create");
        rejects(wrap("propose_vaccination_schedule", args.replace("\"CATTLE\"", "\"FARM\"")));
        rejects(wrap("propose_vaccination_schedule", args.replace("\"plannedDosage\":\"2 ml\",", "")));
        rejects(wrap("propose_vaccination_schedule", args.replace("\"scheduledDate\":\"2026-10-03\"",
                "\"scheduledDate\":\"2026-10-03\",\"execute\":true")));
    }

    @Test
    void salePlanCandidateIsTypedAndCannotHidePaymentOrMoreThanTwentyCattle() {
        String args = """
                {"name":"Đợt A","expectedSaleDate":"2026-10-03",
                 "items":[{"cattleId":"22222222-2222-2222-2222-222222222222",
                           "preparationStatus":"PLANNED"}]}
                """;
        AgentActionDraftChoice.ProposeTyped typed = (AgentActionDraftChoice.ProposeTyped)
                decoder.decode(wrap("propose_sale_plan", args));
        assertThat(typed.toolName()).isEqualTo("sale_plan.create");
        rejects(wrap("propose_sale_plan", args.replace("\"name\"", "\"paymentId\":\"forged\",\"name\"")));
        rejects(wrap("propose_sale_plan", args.replace("\"preparationStatus\"",
                "\"saleTransactionId\":\"forged\",\"preparationStatus\"")));
        String item = "{\"cattleId\":\"22222222-2222-2222-2222-222222222222\","
                + "\"preparationStatus\":\"PLANNED\"}";
        rejects(wrap("propose_sale_plan", "{\"name\":\"Đợt A\",\"expectedSaleDate\":\"2026-10-03\","
                + "\"items\":[" + String.join(",", Collections.nCopies(21, item)) + "]}"));
    }

    @Test
    void careRecordRequiresObservedResultAndRejectsHiddenCompletion() {
        String args = """
                {"cattleId":"22222222-2222-2222-2222-222222222222",
                 "performedAt":"2026-09-28T10:00","content":"kiểm tra móng","result":"bình thường"}
                """;
        AgentActionDraftChoice.ProposeTyped typed = (AgentActionDraftChoice.ProposeTyped)
                decoder.decode(wrap("propose_care_record", args));
        assertThat(typed.toolName()).isEqualTo("care_record.create");
        rejects(wrap("propose_care_record", args.replace(",\"result\":\"bình thường\"", "")));
        rejects(wrap("propose_care_record", args.replace("\"content\"",
                "\"completed\":true,\"content\"")));
    }

    @Test
    void actualRecordCandidatesRequireObservedQuantityAndDose() {
        String feeding = """
                {"barnId":"22222222-2222-2222-2222-222222222222",
                 "feedTypeId":"33333333-3333-3333-3333-333333333333",
                 "actualQuantity":5,"fedAt":"2026-09-28T10:00"}
                """;
        assertThat(((AgentActionDraftChoice.ProposeTyped) decoder.decode(
                wrap("propose_feeding_log", feeding))).toolName()).isEqualTo("feeding_log.create");
        rejects(wrap("propose_feeding_log", feeding.replace("\"actualQuantity\":5,", "")));
        rejects(wrap("propose_feeding_log", feeding.replace("\"actualQuantity\"",
                "\"costAmount\":999,\"actualQuantity\"")));

        String vaccination = """
                {"cattleId":"22222222-2222-2222-2222-222222222222",
                 "vaccineName":"LSD-Vax","dosage":"2 ml","vaccinatedAt":"2026-09-28T10:00"}
                """;
        assertThat(((AgentActionDraftChoice.ProposeTyped) decoder.decode(
                wrap("propose_vaccination_record", vaccination))).toolName())
                .isEqualTo("vaccination_record.create");
        rejects(wrap("propose_vaccination_record", vaccination.replace("\"dosage\":\"2 ml\",", "")));
        rejects(wrap("propose_vaccination_record", vaccination.replace("\"dosage\"",
                "\"treatment\":\"injected\",\"dosage\"")));
    }

    @Test
    void decodesMissingDetailsWithoutAProposal() {
        assertThat(decoder.decode(wrap("no_action", """
                {"reason":"MISSING_DETAILS","missingField":"SCHEDULED_AT"}
                """))).isEqualTo(new AgentActionDraftChoice.NoAction(
                AgentActionDraftChoice.Reason.MISSING_DETAILS,
                AgentActionDraftChoice.MissingField.SCHEDULED_AT));
        assertThat(decoder.decode(wrap("no_action", """
                {"reason":"UNSUPPORTED","missingField":null}
                """))).isEqualTo(new AgentActionDraftChoice.NoAction(
                AgentActionDraftChoice.Reason.UNSUPPORTED, null));
        assertThat(decoder.decode(wrap("propose_care_schedule", """
                {"cattleCode":"BO-01","taskContent":"Vệ sinh","scheduledAt":"2026-10-03T08:30","priority":null,"durationMinutes":null}
                """))).isEqualTo(new AgentActionDraftChoice.Propose(
                "BO-01", "Vệ sinh", "2026-10-03T08:30", null, null));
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
