package com.smartcattle.core_service.domain.business_tool;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.business_tool.proposal.ActionPayloadCodec;
import com.smartcattle.core_service.domain.business_tool.dto.BusinessToolDtos.Definition;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolCatalog;
import com.smartcattle.core_service.domain.business_tool.service.BusinessToolProposalInput;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DelegatedProposalInputTest {
    private final JsonMapper json = JsonMapper.builder().findAndAddModules().build();
    private final BusinessToolCatalog catalog = new BusinessToolCatalog(json);
    private final BusinessToolProposalInput input = new BusinessToolProposalInput(new ActionPayloadCodec(json), json);
    private final Definition definition = catalog.writeDefinitions().stream()
            .filter(item -> item.name().equals("care_schedule.propose_create")).findFirst().orElseThrow();

    @Test void omittedAndExplicitSelfRetainTheExactLegacyCanonicalFingerprint() {
        ObjectNode body = body();
        var legacy = input.parse(definition, "care_schedule.create", body);
        body.put("approvalMode", "SELF");
        var explicit = input.parse(definition, "care_schedule.create", body);
        assertThat(explicit.fingerprint()).isEqualTo(legacy.fingerprint());
        assertThat(explicit.command()).isEqualTo(legacy.command());
    }

    @Test void ownerUsesSeparateFingerprintWithoutChangingTypedPayload() {
        ObjectNode body = body();
        var self = input.parse(definition, "care_schedule.create", body);
        body.put("approvalMode", "OWNER");
        var owner = input.parse(definition, "care_schedule.create", body);
        assertThat(owner.command()).isEqualTo(self.command());
        assertThat(owner.fingerprint()).matches("[a-f0-9]{64}").isNotEqualTo(self.fingerprint());
        ((ObjectNode) body.path("arguments")).put("taskContent", "  Fixture content  ");
        assertThat(input.parse(definition, "care_schedule.create", body).fingerprint()).isEqualTo(owner.fingerprint());
    }

    @Test void approvalModeIsClosedAndCannotBeSmuggledInsideDomainArguments() {
        for (String mode : new String[] {"owner", " OWNER ", "ADMIN", "", "AUTO"}) {
            ObjectNode body = body().put("approvalMode", mode);
            assertThatThrownBy(() -> input.parse(definition, "care_schedule.create", body)).isInstanceOf(AppException.class);
        }
        ObjectNode nullMode = body(); nullMode.putNull("approvalMode");
        assertThatThrownBy(() -> input.parse(definition, "care_schedule.create", nullMode)).isInstanceOf(AppException.class);
        ObjectNode nested = body(); ((ObjectNode) nested.path("arguments")).put("approvalMode", "OWNER");
        assertThatThrownBy(() -> input.parse(definition, "care_schedule.create", nested)).isInstanceOf(AppException.class);
        ObjectNode forged = body().put("requesterId", UUID.randomUUID().toString());
        assertThatThrownBy(() -> input.parse(definition, "care_schedule.create", forged)).isInstanceOf(AppException.class);
    }

    @Test void parsedOwnerModeCannotSilentlyDowngradeToSelfInAdapterDispatch() {
        ObjectNode body = body().put("approvalMode", "OWNER");
        assertThat(input.parse(definition, "care_schedule.create", body).approvalMode().name()).isEqualTo("OWNER");
    }

    private ObjectNode body() {
        ObjectNode body = json.createObjectNode(); body.put("idempotencyKey", UUID.randomUUID().toString());
        ObjectNode arguments = body.putObject("arguments");
        arguments.put("barnId", "00000000-0000-0000-0000-000000000001");
        arguments.put("taskContent", "Fixture content"); arguments.put("priority", "NORMAL");
        arguments.put("scheduledAt", "2035-01-01T10:00:00"); arguments.put("durationMinutes", 30);
        return body;
    }
}
