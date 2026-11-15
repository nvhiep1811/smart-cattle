package com.smartcattle.core_service.domain.attachment.internal;

import com.smartcattle.core_service.config.properties.AttachmentProperties;
import com.smartcattle.core_service.integration.attachment.AttachmentObjectStorage;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AttachmentRecoveryClockTest {
    @Test void eachClaimUsesFreshTimeRatherThanTheBatchScanTimestamp() {
        var journal = mock(AttachmentUploadJournal.class);
        Instant scan = Instant.now().minusSeconds(240);
        when(journal.due(scan)).thenReturn(List.of(UUID.randomUUID(), UUID.randomUUID()));
        var service = new AttachmentRecoveryService(new AttachmentProperties(true, 1024, 1024), journal,
                mock(AttachmentObjectStorage.class), mock(AttachmentConcurrencyGuard.class), Duration.ofSeconds(120));
        Instant beforeClaims = Instant.now();

        assertThat(service.runOnce(scan)).isZero();

        var times = ArgumentCaptor.forClass(Instant.class);
        verify(journal, times(2)).claimWork(any(UUID.class), times.capture());
        assertThat(times.getAllValues()).allSatisfy(time -> assertThat(time).isAfterOrEqualTo(beforeClaims));
    }

    @Test void explicitlyAdvancedScanTimeIsNotMovedBackwards() {
        var journal = mock(AttachmentUploadJournal.class);
        Instant scan = Instant.now().plusSeconds(3600);
        when(journal.due(scan)).thenReturn(List.of(UUID.randomUUID()));
        var service = new AttachmentRecoveryService(new AttachmentProperties(true, 1024, 1024), journal,
                mock(AttachmentObjectStorage.class), mock(AttachmentConcurrencyGuard.class), Duration.ofSeconds(120));
        service.runOnce(scan);
        verify(journal).claimWork(any(UUID.class), eq(scan));
    }
}
