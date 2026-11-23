package com.smartcattle.core_service.contract;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.FileSummary;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.State;
import com.smartcattle.core_service.domain.farm.dto.MembershipDto;
import com.smartcattle.core_service.domain.farm.entity.Farm;
import com.smartcattle.core_service.domain.farm.entity.FarmMembership;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/** Public wire projections must not change when their Java owner/package changes. */
class ModuleBoundaryCharacterizationTest {
    private static final UUID ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID FARM = UUID.fromString("00000000-0000-0000-0000-000000000002");

    @Test void bothMappersKeepMembershipRoleAndStatusWireNames() throws Exception {
        var membership = new MembershipDto(ID, FARM, "Example farm", FarmRole.FARM_OWNER,
                FarmMembership.Status.ACTIVE, Farm.Status.ACTIVE);
        String expected = """
                {"id":"00000000-0000-0000-0000-000000000001",
                 "farmId":"00000000-0000-0000-0000-000000000002","farmName":"Example farm",
                 "role":"FARM_OWNER","status":"ACTIVE","farmStatus":"ACTIVE"}
                """;
        var oldMapper = new ObjectMapper();
        var oldTree = oldMapper.valueToTree(membership);
        assertThat(oldTree).isEqualTo(oldMapper.readTree(expected));
        var mapper = JsonMapper.builder().build();
        var tree = mapper.valueToTree(membership);
        assertThat(tree).isEqualTo(mapper.readTree(expected));
    }

    @Test void attachmentSummaryKeepsItsPublicFieldsWithoutPrivateStorageMetadata() {
        var summary = new FileSummary(ID, "evidence.pdf", "application/pdf", 120L, State.BOUND,
                "/api/v1/attachments/00000000-0000-0000-0000-000000000001/content");
        var mapper = JsonMapper.builder().build();
        var tree = mapper.readTree(mapper.writeValueAsString(summary));
        assertThat(tree).isEqualTo(mapper.readTree("""
                {"id":"00000000-0000-0000-0000-000000000001","fileName":"evidence.pdf",
                 "mediaType":"application/pdf","sizeBytes":120,"state":"BOUND",
                 "downloadPath":"/api/v1/attachments/00000000-0000-0000-0000-000000000001/content"}
                """));
    }
}
