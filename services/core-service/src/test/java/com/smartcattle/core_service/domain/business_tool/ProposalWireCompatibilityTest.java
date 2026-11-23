package com.smartcattle.core_service.domain.business_tool;

import com.smartcattle.core_service.domain.business_tool.api.BusinessActionCommand;
import com.smartcattle.core_service.domain.business_tool.proposal.ActionPayloadCodec;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolCatalog;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolProposalInput;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;

/** Historical persisted payloads/fingerprints must survive a Java ownership/class-name change. */
class ProposalWireCompatibilityTest {
    private final JsonMapper json = JsonMapper.builder().findAndAddModules().build();
    private final ActionPayloadCodec codec = new ActionPayloadCodec(json);

    @Test void carePayloadKeepsExplicitNullsLocalTimeAndNoClassNameMetadata() {
        String historical = """
                {"barnId":"00000000-0000-0000-0000-000000000001","cattleId":null,
                 "taskContent":"Fixture content","scheduledAt":"2035-01-01T10:00:00",
                 "priority":"NORMAL","assignedMembershipId":null,"durationMinutes":30}
                """;
        var command = codec.parseStored("care_schedule.create", json.readTree(historical));
        assertThat(command).isInstanceOf(BusinessActionCommand.CareSchedule.class);
        assertThat(json.readTree(json.writeValueAsString(command.payload()))).isEqualTo(json.readTree(historical));
    }

    @Test void cattleObservationAndImmutableBasisPayloadsRemainReadableWithoutRebasing() {
        Map<String,String> historical = Map.of(
                "growth_record.create", """
                    {"cattleId":"00000000-0000-0000-0000-000000000001",
                     "measuredAt":"2035-01-01T10:00:00","weightKg":125.25,"note":null}
                    """,
                "cattle_movement.create", """
                    {"cattleId":"00000000-0000-0000-0000-000000000001",
                     "toBarnId":"00000000-0000-0000-0000-000000000002",
                     "movedAt":"2035-01-01T10:00:00","reason":"Reassigned"}
                    """);
        historical.forEach((tool,payload) -> assertThat(json.readTree(json.writeValueAsString(
                codec.parseStored(tool,json.readTree(payload)).payload()))).isEqualTo(json.readTree(payload)));
    }

    @Test void selfAndOwnerFingerprintsMatchHandWrittenLegacyCanonicalBytes() throws Exception {
        var catalog = new BusinessToolCatalog(json);
        var input = new BusinessToolProposalInput(codec,json);
        var definition = catalog.writeDefinitions().stream()
                .filter(item -> item.name().equals("care_schedule.propose_create")).findFirst().orElseThrow();
        ObjectNode body = (ObjectNode)json.readTree("""
                {"idempotencyKey":"00000000-0000-0000-0000-000000000009","arguments":{
                  "barnId":"00000000-0000-0000-0000-000000000001","taskContent":"Fixture content",
                  "scheduledAt":"2035-01-01T10:00:00","priority":"NORMAL","durationMinutes":30}}
                """);
        String canonical = "{\"assignedMembershipId\":null,\"barnId\":\"00000000-0000-0000-0000-000000000001\","
                + "\"cattleId\":null,\"durationMinutes\":30,\"priority\":\"NORMAL\","
                + "\"scheduledAt\":\"2035-01-01T10:00:00\",\"taskContent\":\"Fixture content\"}";
        for (String mode : List.of("SELF","OWNER")) {
            body.put("approvalMode",mode);
            String bytes = mode.equals("OWNER") ? "worker-owner-v1\0OWNER\0care_schedule.create\0" + canonical : canonical;
            String expected = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(bytes.getBytes(StandardCharsets.UTF_8)));
            assertThat(input.parse(definition,"care_schedule.create",body).fingerprint()).isEqualTo(expected);
        }
    }
}
