package com.smartcattle.core_service.domain.agent.planning;

import com.smartcattle.core_service.domain.agent.api.AgentIntent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import org.junit.jupiter.api.Test;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GeminiIntentDecoderTest {
    private final GeminiIntentDecoder decoder = new GeminiIntentDecoder(new ObjectMapper());

    @Test
    void actualGatewayRequestAdvertisesTheNewBoundedReads() throws Exception {
        var request = AgentModelPrompts.intent("Xem lịch sử bò và tình trạng phân công", List.of());
        var names = new ObjectMapper().readTree(request.outputSchema()).at("/properties/toolName/enum");
        assertThat(names).anyMatch(n -> n.asText().equals("cattle.history"))
                .anyMatch(n -> n.asText().equals("work.availability"))
                .noneMatch(n -> n.asText().equals("work.assignee.list"));
        for (String kind : List.of("READ", "ADVICE")) {
            assertUnavailable(wrapper("""
                    {"kind":"%s","toolName":"work.assignee.list","arguments":{}}
                    """.formatted(kind)));
        }
    }

    @Test
    void historyAndExactAvailabilityWorkForReadAndAdviceButNeverBroadenTheWindow() {
        for (String kind : new String[]{"READ", "ADVICE"}) {
            AgentIntent history = decoder.decodeContent("""
                    {"kind":"%s","toolName":"cattle.history","arguments":{"resourceId":"00000000-0000-0000-0000-000000000001"}}
                    """.formatted(kind));
            assertThat(history.resourceId()).isEqualTo("00000000-0000-0000-0000-000000000001");
            AgentIntent window = decoder.decodeContent("""
                    {"kind":"%s","toolName":"work.availability","arguments":{"from":"2090-01-02T08:00:00","to":"2090-01-03T08:00:00"}}
                    """.formatted(kind));
            assertThat(window.from()).isEqualTo("2090-01-02T08:00:00");
            assertThat(window.to()).isEqualTo("2090-01-03T08:00:00");
        }
        for (String arguments : new String[]{"{}", "{\"from\":\"2090-01-02T08:00:00\"}",
                "{\"from\":\"2090-01-02\",\"to\":\"2090-01-03\"}",
                "{\"from\":\"2090-01-02T08:00:00\",\"to\":\"2090-01-02T08:00:00\"}",
                "{\"from\":\"2090-01-02T08:00:00\",\"to\":\"2090-01-03T08:00:01\"}",
                "{\"from\":\"2090-01-02T08:00:00\",\"to\":\"2090-01-03T08:00:00\",\"resourceId\":\"00000000-0000-0000-0000-000000000001\"}",
                "{\"from\":\"2090-01-02T08:00:00\",\"to\":\"2090-01-03T08:00:00\",\"searchUntil\":\"2090-01-04T08:00:00\"}"}) {
            assertUnavailable(wrapper("{\"kind\":\"READ\",\"toolName\":\"work.availability\",\"arguments\":" + arguments + "}"));
        }
        assertUnavailable(wrapper("""
                {"kind":"ADVICE","toolName":"cattle.history","arguments":{"resourceId":"1-1-1-1-1"}}
                """));
    }

    @Test
    void typedAdviceAndLegacyReadDecodeStrictly() {
        String id = "00000000-0000-0000-0000-000000000001";
        for (String kind : new String[]{"READ", "ADVICE"}) {
            for (String tool : new String[]{"barn.get", "production_batch.get", "cattle.get", "work.get"}) {
                String payload = wrapper("{\"kind\":\"" + kind
                        + "\",\"toolName\":\"" + tool + "\",\"arguments\":{\"resourceId\":\"" + id + "\"}}");
                assertThatCode(() -> decoder.decode(payload)).doesNotThrowAnyException();
                AgentIntent result = decoder.decode(wrapper("{\"kind\":\"" + kind
                        + "\",\"toolName\":\"" + tool + "\",\"arguments\":{\"resourceId\":\"" + id + "\"}}"));
                assertThat(result.resourceId()).isEqualTo(id);
                assertThat(result.kind().name()).isEqualTo(kind);
            }
            for (String tool : new String[]{"barn.list", "production_batch.list"}) {
                assertThat(decoder.decode(wrapper("{\"kind\":\"" + kind
                        + "\",\"toolName\":\"" + tool + "\",\"arguments\":{}}" )).toolName()).isEqualTo(tool);
            }
        }
        assertThat(decoder.decode(wrapper("{\"toolName\":\"cattle.list\",\"search\":\"BO-01\"}"))
                .search()).isEqualTo("BO-01");
        for (String bad : new String[]{
                "{\"kind\":\"ADVICE\",\"toolName\":\"barn.get\",\"arguments\":{}}",
                "{\"kind\":\"ADVICE\",\"toolName\":\"barn.get\",\"arguments\":{\"resourceId\":\"1-1-1-1-1\"}}",
                "{\"kind\":\"ADVICE\",\"toolName\":\"barn.list\",\"arguments\":{\"search\":\"all\"}}",
                "{\"kind\":\"ADVICE\",\"toolName\":\"cattle.delete\",\"arguments\":{}}",
                "{\"kind\":\"ADVICE\",\"toolName\":\"none\",\"arguments\":{\"resourceId\":\"" + id + "\"}}",
                "{\"kind\":\"ADVICE\",\"toolName\":\"finance.summary\",\"arguments\":{\"from\":\"2026-02-30\",\"to\":\"2026-03-01\"}}",
                "{\"kind\":\"ADVICE\",\"toolName\":\"barn.list\",\"arguments\":{\"resourceId\":\"" + id + "\"}}",
                "{\"kind\":\"ADVICE\",\"toolName\":\"barn.list\",\"arguments\":{\"search\":\"all\",\"search\":\"all\"}}"}) {
            assertUnavailable(wrapper(bad));
        }
    }

    @Test
    void acceptsOnlyOneKnownReadIntentFromProviderResponse() {
        String response = """
                {"candidates":[{"finishReason":"STOP","content":{"parts":[{"text":"{\\"toolName\\":\\"cattle.get\\",\\"cattleId\\":\\"00000000-0000-0000-0000-000000000001\\"}"}]}}]}
                """;
        assertThat(decoder.decode(response)).isEqualTo(new AgentIntent(
                "cattle.get", "00000000-0000-0000-0000-000000000001", null));
    }

    @Test
    void newKindsDecodeAndLegacyCattleStillWorks() throws Exception {
        ObjectMapper json = new ObjectMapper();
        AgentIntent read = decoder.decode(wrapper("""
                {"kind":"READ","toolName":"cattle.get","arguments":{"resourceId":"00000000-0000-0000-0000-000000000001"}}
                """));
        assertThat(read.toolName()).isEqualTo("cattle.get");
        assertThat(read.cattleId()).isEqualTo("00000000-0000-0000-0000-000000000001");
        assertThat(json.valueToTree(read).path("kind").asText()).isEqualTo("READ");
        for (String kind : new String[]{"ADVICE", "UNSUPPORTED"}) {
            AgentIntent intent = decoder.decode(wrapper("{\"kind\":\"" + kind
                    + "\",\"toolName\":\"none\",\"arguments\":{}}"));
            assertThat(json.valueToTree(intent).path("kind").asText()).isEqualTo(kind);
        }
        AgentIntent clarification = decoder.decode(wrapper("""
                {"kind":"CLARIFICATION","toolName":"none","arguments":{"missingField":"DATE"}}
                """));
        assertThat(json.valueToTree(clarification).path("kind").asText()).isEqualTo("CLARIFICATION");
        assertThat(decoder.decode(wrapper("{\"toolName\":\"cattle.list\",\"search\":\"BO-01\"}"))
                .toolName()).isEqualTo("cattle.list");
    }

    @Test
    void providerCannotChooseServerOwnedFailureKind() {
        assertUnavailable(wrapper("""
                {"kind":"FAILURE","toolName":"none","arguments":{}}
                """));
    }

    @Test
    void operationalReadToolsRequireExactArguments() {
        AgentIntent list = decoder.decode(wrapper("""
                {"kind":"READ","toolName":"care.schedule.list","arguments":{}}
                """));
        assertThat(list.toolName()).isEqualTo("care.schedule.list");
        AgentIntent get = decoder.decode(wrapper("""
                {"kind":"READ","toolName":"work.get","arguments":{"resourceId":"00000000-0000-0000-0000-000000000001"}}
                """));
        assertThat(get.resourceId()).isEqualTo("00000000-0000-0000-0000-000000000001");
        AgentIntent inbox = decoder.decode(wrapper("""
                {"kind":"READ","toolName":"notifications.list","arguments":{"unreadOnly":true}}
                """));
        assertThat(inbox.unreadOnly()).isTrue();
        assertThat(decoder.decode(wrapper("""
                {"kind":"READ","toolName":"notifications.list","arguments":{"unreadOnly":null}}
                """)).unreadOnly()).isNull();
        assertThat(decoder.decode(wrapper("""
                {"kind":"READ","toolName":"barn.list","arguments":{"search":null}}
                """)).toolName()).isEqualTo("barn.list");
        assertThat(decoder.decode(wrapper("""
                {"kind":"ADVICE","toolName":"none","arguments":{"missingField":null}}
                """)).toolName()).isEqualTo("none");
        assertUnavailable(wrapper("""
                {"kind":"READ","toolName":"work.list","arguments":{"search":"all"}}
                """));
        assertUnavailable(wrapper("""
                {"kind":"READ","toolName":"feeding.log.get","arguments":{}}
                """));
    }

    @Test
    void financialSummaryNeedsExactDateWindow() {
        AgentIntent intent = decoder.decode(wrapper("""
                {"kind":"READ","toolName":"finance.summary","arguments":{"from":"2026-01-01","to":"2026-02-01"}}
                """));
        assertThat(intent.from()).isEqualTo("2026-01-01");
        assertUnavailable(wrapper("""
                {"kind":"READ","toolName":"finance.summary","arguments":{"from":"2026-01-01"}}
                """));
        assertUnavailable(wrapper("""
                {"kind":"READ","toolName":"finance.summary","arguments":{"from":"2026-01-01","to":"2026-02-01","resourceId":"00000000-0000-0000-0000-000000000001"}}
                """));
    }

    @Test
    void expenseAndSalePlanReadsRequireBoundedArguments() {
        AgentIntent expense = decoder.decode(wrapper("""
                {"kind":"READ","toolName":"expense.list","arguments":{}}
                """));
        assertThat(expense.toolName()).isEqualTo("expense.list");
        AgentIntent plan = decoder.decode(wrapper("""
                {"kind":"READ","toolName":"sale.plan.get","arguments":{"resourceId":"00000000-0000-0000-0000-000000000001"}}
                """));
        assertThat(plan.resourceId()).isEqualTo("00000000-0000-0000-0000-000000000001");
        assertUnavailable(wrapper("""
                {"kind":"READ","toolName":"expense.list","arguments":{"search":"all"}}
                """));
    }

    @Test
    void healthAndDiagnosisReadsRejectFiltersAndNeedExactIds() {
        assertThat(decoder.decode(wrapper("""
                {"kind":"READ","toolName":"health.record.list","arguments":{}}
                """)).toolName()).isEqualTo("health.record.list");
        assertThat(decoder.decode(wrapper("""
                {"kind":"READ","toolName":"diagnosis.history","arguments":{"resourceId":"00000000-0000-0000-0000-000000000001"}}
                """)).resourceId()).isEqualTo("00000000-0000-0000-0000-000000000001");
        assertUnavailable(wrapper("""
                {"kind":"READ","toolName":"diagnosis.history","arguments":{}}
                """));
        assertUnavailable(wrapper("""
                {"kind":"READ","toolName":"health.record.list","arguments":{"search":"all"}}
                """));
    }

    @Test
    void growthFcrAndSaleTransactionArgumentsStayBounded() {
        assertThat(decoder.decode(wrapper("""
                {"kind":"READ","toolName":"growth.report","arguments":{"from":"2026-01-01","to":"2026-02-01"}}
                """)).toolName()).isEqualTo("growth.report");
        assertThat(decoder.decode(wrapper("""
                {"kind":"READ","toolName":"fcr.summary","arguments":{"resourceId":"00000000-0000-0000-0000-000000000001","from":"2026-01-01T00:00:00","to":"2026-01-02T00:00:00"}}
                """)).toolName()).isEqualTo("fcr.summary");
        assertThat(decoder.decode(wrapper("""
                {"kind":"READ","toolName":"sale.transaction.list","arguments":{}}
                """)).toolName()).isEqualTo("sale.transaction.list");
        assertUnavailable(wrapper("""
                {"kind":"READ","toolName":"growth.report","arguments":{}}
                """));
        assertUnavailable(wrapper("""
                {"kind":"READ","toolName":"fcr.summary","arguments":{"from":"2026-01-01","to":"2026-01-02"}}
                """));
        assertUnavailable(wrapper("""
                {"kind":"READ","toolName":"fcr.summary","arguments":{"from":"2026-01-01T00:00:00","to":"2026-01-02T00:00:00"}}
                """));
    }

    @Test
    void farmReportToolsHaveExactSnapshotOrDateWindowArguments() {
        assertThat(decoder.decode(wrapper("""
                {"kind":"READ","toolName":"herd.report","arguments":{}}
                """)).toolName()).isEqualTo("herd.report");

        for (String tool : new String[]{"health.report", "feeding.report"}) {
            AgentIntent report = decoder.decode(wrapper("""
                    {"kind":"READ","toolName":"%s","arguments":{"from":"2026-01-01","to":"2026-02-01"}}
                    """.formatted(tool)));
            assertThat(report.toolName()).isEqualTo(tool);
            assertThat(report.from()).isEqualTo("2026-01-01");
            assertThat(report.to()).isEqualTo("2026-02-01");
        }

        assertUnavailable(wrapper("""
                {"kind":"READ","toolName":"herd.report","arguments":{"from":"2026-01-01"}}
                """));
        assertUnavailable(wrapper("""
                {"kind":"READ","toolName":"health.report","arguments":{"from":"2026-01-01"}}
                """));
        assertUnavailable(wrapper("""
                {"kind":"READ","toolName":"feeding.report","arguments":{"from":"2026-01-01","to":"2026-02-01","resourceId":"00000000-0000-0000-0000-000000000001"}}
                """));
    }

    @Test
    void mixedFieldsAndUnknownToolFailClosed() {
        for (String modelOutput : new String[]{
                "{\"kind\":\"READ\",\"toolName\":\"cattle.get\",\"cattleId\":\"00000000-0000-0000-0000-000000000001\",\"arguments\":{}}",
                "{\"kind\":\"READ\",\"toolName\":\"payment.create\",\"arguments\":{}}",
                "{\"kind\":\"ADVICE\",\"toolName\":\"none\",\"arguments\":{\"farmId\":\"forged\"}}",
                "{\"kind\":\"READ\",\"toolName\":\"cattle.get\",\"arguments\":{\"resourceId\":\"bad\"}}",
                "{\"kind\":\"CLARIFICATION\",\"toolName\":\"none\",\"arguments\":{\"missingField\":\"PASSWORD\"}}"}) {
            assertUnavailable(wrapper(modelOutput));
        }
    }

    @Test
    void rejectsIncompleteOrMissingFinishReasonEvenWithValidIntent() {
        String complete = wrapper("{\"toolName\":\"cattle.list\",\"search\":\"BO-01\"}");
        assertThat(decoder.decode(complete).toolName()).isEqualTo("cattle.list");
        for (String reason : new String[]{"MAX_TOKENS", "SAFETY", "RECITATION", "OTHER", "stop", ""}) {
            assertUnavailable(complete.replace("\"STOP\"", "\"" + reason + "\""));
        }
        assertUnavailable(complete.replace("\"finishReason\":\"STOP\",", ""));
        assertUnavailable(complete.replace("\"STOP\"", "null"));
        assertUnavailable(complete.replace("\"STOP\"", "123"));
    }

    @Test
    void rejectsMutationNameAndForgedFarmIdBeforeAnyToolCanRun() {
        for (String modelOutput : new String[]{
                "{\"toolName\":\"cattle.delete\",\"cattleId\":\"00000000-0000-0000-0000-000000000001\"}",
                "{\"toolName\":\"cattle.get\",\"cattleId\":\"00000000-0000-0000-0000-000000000001\",\"farmId\":\"forged\"}"}) {
            assertThatThrownBy(() -> decoder.decode(wrapper(modelOutput)))
                    .isInstanceOfSatisfying(AppException.class,
                            error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
        }
    }

    @Test
    void missingOrMalformedProviderResponseFailsClosed() {
        for (String response : new String[]{"", "{}", "{broken", wrapper("{not-json")}) {
            assertThatThrownBy(() -> decoder.decode(response))
                    .isInstanceOfSatisfying(AppException.class,
                            error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
        }
    }

    @Test
    void rejectsDuplicateKeysInProviderEnvelopeAndIntent() {
        String duplicateEnvelope = "{\"candidates\":[]," + wrapper("{\"toolName\":\"none\"}").substring(1);
        assertUnavailable(duplicateEnvelope);
        assertUnavailable(wrapper("{\"toolName\":\"none\",\"toolName\":\"cattle.list\",\"search\":\"BO\"}"));
    }

    @Test
    void rejectsMultipleCandidatesEvenWhenFirstOneIsAllowed() {
        String candidate = "{\"finishReason\":\"STOP\",\"content\":{\"parts\":[{\"text\":\"{\\\"toolName\\\":\\\"none\\\"}\"}]}}";
        assertUnavailable("{\"candidates\":[" + candidate + "," + candidate + "]}");
    }

    @Test
    void limitsProviderResponseByUtf8Bytes() {
        String valid = wrapper("{\"toolName\":\"none\"}");
        String oversized = valid.substring(0, valid.length() - 1)
                + ",\"usageMetadata\":\"" + "é".repeat(33000) + "\"}";
        assertUnavailable(oversized);
    }

    @Test
    void rejectsTrailingJsonAfterProviderEnvelopeOrIntent() {
        assertUnavailable(wrapper("{\"toolName\":\"none\"}") + " {\"candidates\":[]}");
        assertUnavailable(wrapper("{\"toolName\":\"none\"} {\"toolName\":\"cattle.list\"}"));
    }

    @Test
    void cattleCodeIsAdvertisedSupportedOnAnimalReadsAndAdviceAndRejectedWhenInvalidOrUnsupported() throws Exception {
        var request = AgentModelPrompts.intent("Xem lịch sử bò SC-001", List.of());
        var argsSchema = new ObjectMapper().readTree(request.outputSchema()).at("/properties/arguments/properties");
        assertThat(argsSchema.has("cattleCode")).isTrue();

        for (String kind : new String[]{"READ", "ADVICE"}) {
            for (String tool : List.of("cattle.get", "cattle.growth", "cattle.history", "vaccination.record.list", "growth.report")) {
                String args = "growth.report".equals(tool)
                        ? "{\"cattleCode\":\"SC-001\",\"from\":\"2026-09-01\",\"to\":\"2026-10-01\"}"
                        : "{\"cattleCode\":\"SC-001\"}";
                AgentIntent intent = decoder.decodeContent("""
                        {"kind":"%s","toolName":"%s","arguments":%s}
                        """.formatted(kind, tool, args));
                assertThat(intent.cattleCode()).isEqualTo("SC-001");
                if ("ADVICE".equals(kind)) {
                    assertThat(intent.asRead().cattleCode()).isEqualTo("SC-001");
                }
            }
        }

        AgentIntent clarification = decoder.decodeContent("""
                {"kind":"CLARIFICATION","toolName":"none","arguments":{"missingField":"OBJECT"}}
                """);
        assertThat(clarification.cattleCode()).isNull();
        AgentIntent partialClarification = decoder.decodeContent("""
                {"kind":"CLARIFICATION","toolName":"growth.report","arguments":{"cattleCode":"SC-001","missingField":"SCOPE"}}
                """);
        assertThat(partialClarification.cattleCode()).isEqualTo("SC-001");

        assertUnavailable(wrapper("{\"kind\":\"CLARIFICATION\",\"toolName\":\"none\",\"arguments\":{\"cattleCode\":\"SC-001\",\"missingField\":\"OBJECT\"}}"));
        assertUnavailable(wrapper("{\"kind\":\"READ\",\"toolName\":\"none\",\"arguments\":{\"cattleCode\":\"SC-001\"}}"));
        assertUnavailable(wrapper("{\"kind\":\"READ\",\"toolName\":\"cattle.get\",\"arguments\":{\"resourceId\":\"00000000-0000-0000-0000-000000000001\",\"cattleCode\":\"SC-001\"}}"));
        assertUnavailable(wrapper("{\"kind\":\"READ\",\"toolName\":\"barn.get\",\"arguments\":{\"cattleCode\":\"SC-001\"}}"));
        assertUnavailable(wrapper("{\"kind\":\"READ\",\"toolName\":\"cattle.list\",\"arguments\":{\"cattleCode\":\"SC-001\"}}"));
        assertUnavailable(wrapper("{\"kind\":\"READ\",\"toolName\":\"cattle.get\",\"arguments\":{\"cattleCode\":\"   \"}}"));
        assertUnavailable(wrapper("{\"kind\":\"READ\",\"toolName\":\"cattle.get\",\"arguments\":{\"cattleCode\":\"" + "A".repeat(65) + "\"}}"));
        assertUnavailable(wrapper("{\"kind\":\"READ\",\"toolName\":\"cattle.get\",\"arguments\":{\"cattleCode\":\"SC\\n01\"}}"));

        ObjectMapper mapper = new ObjectMapper();
        AgentIntent legacySnapshot = mapper.readValue("""
                {"kind":"READ","toolName":"cattle.get","resourceId":"00000000-0000-0000-0000-000000000001","search":null,"from":null,"to":null,"unreadOnly":null,"missingField":null}
                """, AgentIntent.class);
        assertThat(legacySnapshot.cattleCode()).isNull();
        assertThat(legacySnapshot.resourceId()).isEqualTo("00000000-0000-0000-0000-000000000001");
        assertThatThrownBy(() -> mapper.readValue("""
                {"kind":"READ","toolName":"cattle.get","unknownField":"bad"}
                """, AgentIntent.class)).isInstanceOf(Exception.class);
    }

    private void assertUnavailable(String response) {
        assertThatThrownBy(() -> decoder.decode(response))
                .isInstanceOfSatisfying(AppException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
    }

    private String wrapper(String modelOutput) {
        try {
            return "{\"candidates\":[{\"finishReason\":\"STOP\",\"content\":{\"parts\":[{\"text\":"
                    + new ObjectMapper().writeValueAsString(modelOutput) + "}]}}]}";
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }
}
