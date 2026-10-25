package com.smartcattle.core_service.domain.business_tool;

import com.smartcattle.core_service.config.properties.DelegatedProposalProperties;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.OwnerSnapshot;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.Origin;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.RequesterSnapshot;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DelegatedProposalPropertiesTest {
    @Test void emptyConfigurationIsOffAndBoundedWithoutMcpSecrets() {
        var props = new Binder(new MapConfigurationPropertySource(Map.of()))
                .bindOrCreate("app.proposals.delegated", DelegatedProposalProperties.class);
        assertThat(props.creationEnabled()).isFalse(); assertThat(props.decisionsEnabled()).isFalse();
        assertThat(props.requesterPendingCap()).isEqualTo(20); assertThat(props.farmPendingCap()).isEqualTo(200);
        assertThat(props.lockTimeout()).isEqualTo(Duration.ofSeconds(5)); assertThat(props.ttl()).isEqualTo(Duration.ofHours(24));
    }
    @Test void operatorCannotAccidentallyRemoveSafetyBounds() {
        assertThatThrownBy(() -> new DelegatedProposalProperties(true, true, 21, 200, null, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DelegatedProposalProperties(true, true, 20, 201, null, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DelegatedProposalProperties(true, true, 20, 200, Duration.ZERO, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DelegatedProposalProperties(true, true, 20, 200, null, Duration.ofHours(25))).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void snapshotsRetainLongVersionsAndRejectMixedSourceBindings() {
        long version = (long) Integer.MAX_VALUE + 5;
        var worker = new RequesterSnapshot(Origin.INTERNAL_AGENT, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                version, version, UUID.randomUUID(), null, null);
        assertThat(worker.tokenVersion()).isEqualTo(version);
        assertThat(new OwnerSnapshot(UUID.randomUUID(), UUID.randomUUID(), version, version).tokenVersion()).isEqualTo(version);
        assertThatThrownBy(() -> new RequesterSnapshot(Origin.MCP, worker.farmId(), worker.userId(), worker.membershipId(),
                version, version, worker.conversationId(), "client", UUID.randomUUID())).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void fractionalMillisecondCannotTurnLockTimeoutOffOrProduceAnEmptyLifetime() {
        assertThatThrownBy(() -> new DelegatedProposalProperties(true, true, 20, 200, Duration.ofNanos(1), null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new DelegatedProposalProperties(true, true, 20, 200, null, Duration.ofNanos(1)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
