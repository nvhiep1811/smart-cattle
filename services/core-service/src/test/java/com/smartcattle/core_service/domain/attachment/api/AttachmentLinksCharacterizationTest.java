package com.smartcattle.core_service.domain.attachment.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.Metadata;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.AccessChannel;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.State;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/** Pins public link behavior independently of Java package ownership. */
class AttachmentLinksCharacterizationTest {
    private static final UUID ID = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID FARM = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final Set<State> UPLOADABLE = Set.of(State.PENDING_UPLOAD, State.QUARANTINED, State.READY);

    @Test void tenantLinksKeepTheirCanonicalRouteAndStateTransitions() {
        check(new Caller(ID, FARM, AccessChannel.TENANT),
                "/api/v1/attachments/00000000-0000-0000-0000-000000000001");
    }

    @Test void adminLinksNeverAccidentallyFallBackToTenantRoutes() {
        check(new Caller(ID, null, AccessChannel.ADMIN),
                "/api/v1/admin/attachments/00000000-0000-0000-0000-000000000001");
    }

    @Test void metadataWireProjectionRemainsEqualForBothJacksonVersions() throws Exception {
        var value = AttachmentLinks.paths(new Caller(ID, FARM, AccessChannel.TENANT),
                new Metadata(ID, State.BOUND, "proof.pdf", "application/pdf", 120L, null, null, null, null));
        String expected = """
                {"id":"00000000-0000-0000-0000-000000000001","state":"BOUND","fileName":"proof.pdf",
                 "mediaType":"application/pdf","sizeBytes":120,"expiresAt":null,"uploadPath":null,
                 "statusPath":"/api/v1/attachments/00000000-0000-0000-0000-000000000001",
                 "downloadPath":"/api/v1/attachments/00000000-0000-0000-0000-000000000001/content"}
                """;
        var jackson2 = new ObjectMapper();
        var tree2 = jackson2.readTree(jackson2.writeValueAsString(value));
        assertThat(tree2).isEqualTo(jackson2.readTree(expected));
        var jackson3 = JsonMapper.builder().build();
        var tree3 = jackson3.readTree(jackson3.writeValueAsString(value));
        assertThat(tree3).isEqualTo(jackson3.readTree(expected));
    }

    private void check(Caller caller, String base) {
        assertThat(AttachmentLinks.path(caller, ID)).isEqualTo(base);
        for (State state : State.values()) {
            var source = new Metadata(ID, state, "proof.pdf", "application/pdf", 120L, null,
                    "untrusted-upload", "untrusted-status", "untrusted-download");
            Metadata links = AttachmentLinks.paths(caller, source);
            assertThat(links.statusPath()).as(state.name()).isEqualTo(base);
            assertThat(links.uploadPath()).as(state.name()).isEqualTo(UPLOADABLE.contains(state) ? base + "/content" : null);
            assertThat(links.downloadPath()).as(state.name()).isEqualTo(state == State.BOUND ? base + "/content" : null);
            assertThat(links.id()).isEqualTo(ID);
            assertThat(links.state()).isSameAs(state);
            assertThat(links.fileName()).isEqualTo("proof.pdf");
            assertThat(links.mediaType()).isEqualTo("application/pdf");
            assertThat(links.sizeBytes()).isEqualTo(120L);
            assertThat(links.expiresAt()).isNull();
        }
    }
}
