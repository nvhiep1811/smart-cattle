package com.smartcattle.core_service.integration.attachment;

import com.smartcattle.core_service.testsupport.attachment.AttachmentStorageFixture;
import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AttachmentRecoveryLeaseClockIntegrationTest extends AttachmentStorageFixture {
    @Test void journalNeverGrantsAnAlreadyExpiredLeaseFromAnOldBatchTime() {
        UUID id = intent(3);
        storage.losePutResponse = true;
        assertThatThrownBy(() -> asActor(() -> uploads.upload(caller(), id, "image/png",
                new ByteArrayInputStream(new byte[]{1, 2, 3})))).isInstanceOf(RuntimeException.class);
        expireWriter(id);

        var work = journal.claimWork(id, Instant.now().minusSeconds(240));

        assertThat(work).isNotNull();
        assertThat(jdbc.queryForObject("SELECT io_lease_until > clock_timestamp() FROM attachments WHERE id=?",
                Boolean.class, id)).isTrue();
        // An overlapping recovery cannot take the same object while that newly granted lease is alive.
        assertThat(journal.claimWork(id, Instant.now())).isNull();
        assertThat(reserved(id)).isEqualTo(3);
    }
}
