package com.smartcattle.core_service.domain.business_tool.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.Origin;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.RequesterSnapshot;
import com.smartcattle.core_service.domain.business_tool.spi.ProposalOriginAuthority;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProposalOriginRegistryTest {
    private static final UUID FARM = UUID.fromString("00000000-0000-0000-0000-000000000001");

    @Test void absentOriginCannotBorrowAnotherOriginsAuthority() {
        var registry = new ProposalOriginRegistry(List.of(owner(Origin.INTERNAL_AGENT, true)));
        assertThatThrownBy(() -> registry.requireCurrent(mcp())).isInstanceOfSatisfying(AppException.class,
                error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        assertThat(registry.readableClients(Origin.MCP)).isEmpty();
    }

    @Test void duplicateOriginFailsBeforeAcceptingRequests() {
        assertThatThrownBy(() -> new ProposalOriginRegistry(List.of(owner(Origin.MCP, true), owner(Origin.MCP, false))))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test void disabledAndAbsentSourcesDoNotProduceAReadableQueue() {
        for (var registry : List.of(new ProposalOriginRegistry(List.of()),
                new ProposalOriginRegistry(List.of(owner(Origin.MCP, false))))) {
            assertThatThrownBy(() -> registry.readable(FARM)).isInstanceOfSatisfying(AppException.class,
                    error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
        }
    }

    @Test void eachCurrentCheckUsesTheExactBoundSnapshotAndDoesNotCacheAuthority() {
        var authority = new MutableAuthority();
        var registry = new ProposalOriginRegistry(List.of(authority));
        var requester = mcp();
        registry.requireCurrent(requester);
        assertThat(authority.last).isSameAs(requester);
        authority.enabled = false;
        assertThatThrownBy(() -> registry.requireCurrent(requester)).isInstanceOfSatisfying(AppException.class,
                error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
    }

    @Test void readableOriginsAndClientsStaySourceScopedAndFarmScoped() {
        var registry = new ProposalOriginRegistry(List.of(owner(Origin.INTERNAL_AGENT, false), owner(Origin.MCP, true)));
        assertThat(registry.readable(FARM)).containsExactly(Origin.MCP);
        assertThat(registry.readableClients(Origin.INTERNAL_AGENT)).isEmpty();
        assertThat(registry.readableClients(Origin.MCP)).containsExactly("approved-client");
        assertThatThrownBy(() -> registry.readable(UUID.randomUUID())).isInstanceOf(AppException.class);
    }

    @Test void unexpectedSourceFailuresAreNotSilentlyDowngradedToAvailability() {
        var registry = new ProposalOriginRegistry(List.of(new MutableAuthority() {
            @Override public boolean readable(UUID farm) { throw new AppException(ErrorCode.CONFLICT); }
        }));
        assertThatThrownBy(() -> registry.readable(FARM)).isInstanceOfSatisfying(AppException.class,
                error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
    }

    private ProposalOriginAuthority owner(Origin origin, boolean enabled) {
        return new ProposalOriginAuthority() {
            @Override public Origin origin() { return origin; }
            @Override public void requireCurrent(RequesterSnapshot requester) {
                if (!enabled || !requester.farmId().equals(FARM)) throw new AppException(ErrorCode.FORBIDDEN);
            }
            @Override public boolean readable(UUID farm) { return enabled && FARM.equals(farm); }
            @Override public Set<String> readableClients() {
                return origin == Origin.MCP ? Set.of("approved-client") : Set.of();
            }
        };
    }

    private RequesterSnapshot mcp() {
        return new RequesterSnapshot(Origin.MCP, FARM, UUID.randomUUID(), UUID.randomUUID(), 2, 3,
                null, "approved-client", UUID.randomUUID());
    }

    private static class MutableAuthority implements ProposalOriginAuthority {
        private boolean enabled = true;
        private RequesterSnapshot last;
        @Override public Origin origin() { return Origin.MCP; }
        @Override public boolean readable(UUID farm) { return enabled; }
        @Override public void requireCurrent(RequesterSnapshot requester) {
            last = requester;
            if (!enabled) throw new AppException(ErrorCode.FORBIDDEN);
        }
    }
}
