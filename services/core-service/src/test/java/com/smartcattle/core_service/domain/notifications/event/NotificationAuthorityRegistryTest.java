package com.smartcattle.core_service.domain.notifications.event;

import com.smartcattle.core_service.domain.notifications.api.NotificationEvent;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent.Code;
import com.smartcattle.core_service.domain.notifications.api.NotificationResourceAuthority;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.UUID;
import java.time.Instant;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NotificationAuthorityRegistryTest {
    @Test void missingAuthorityCannotTurnAnAllowlistedCodeIntoAnArbitrarySend() {
        var service = new NotificationEventService(List.of(), null, null, null, null);
        var event = new NotificationEvent(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), Code.HEALTH_RECORDED,
                UUID.randomUUID(), "0", null, Map.of(), Instant.now().plusSeconds(60));
        assertThatThrownBy(() -> service.publish(event)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("resource binding");
    }
    @Test void duplicateAuthoritiesCannotSilentlyReplaceEachOthersSecurityPolicy() {
        NotificationResourceAuthority first = new NotificationResourceAuthority() {
            public Set<Code> codes() { return Set.of(Code.WORK_ASSIGNED); }
            public boolean isCurrent(NotificationEvent event) { return true; }
        };
        NotificationResourceAuthority second = new NotificationResourceAuthority() {
            public Set<Code> codes() { return Set.of(Code.WORK_ASSIGNED); }
            public boolean isCurrent(NotificationEvent event) { return false; }
        };
        assertThatThrownBy(() -> new NotificationEventService(List.of(first, second), null, null, null, null))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Duplicate notification authority");
    }
}
