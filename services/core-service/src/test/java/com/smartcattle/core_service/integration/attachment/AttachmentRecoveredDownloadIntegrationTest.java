package com.smartcattle.core_service.integration.attachment;

import com.smartcattle.core_service.testsupport.attachment.SupportAttachmentFixture;

import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.IntentRequest;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

class AttachmentRecoveredDownloadIntegrationTest extends SupportAttachmentFixture {
    @Test void verifiedRecoveredObjectDownloadsWithoutInventingWriterClosure() throws Exception {
        var output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB), "png", output);
        byte[] png = output.toByteArray();
        UUID id = asActor(() -> intents.create(caller(), "recovered", new IntentRequest(
                Purpose.SUPPORT_CONVERSATION_MESSAGE, parent, null, "fixture.png", "image/png", png.length)).id());
        storage.losePutResponse = true;
        assertThatThrownBy(() -> asActor(() -> uploads.upload(caller(), id, "image/png", new ByteArrayInputStream(png))))
                .isInstanceOf(RuntimeException.class);
        expireWriter(id); recovery.runOnce(Instant.now());
        assertThat(state(id)).isEqualTo("QUARANTINED");
        assertThat(jdbc.queryForObject("SELECT next_io_at>clock_timestamp() FROM attachments WHERE id=?", Boolean.class, id)).isTrue();
        // Advance only the exact fixture past the existing thirty-second recovery backoff.
        jdbc.update("UPDATE attachments SET next_io_at=clock_timestamp()-interval '1 second' WHERE id=?", id);
        assertThat(processing.process(id, attempt(id), jdbc.queryForObject("SELECT version FROM attachments WHERE id=?", Long.class, id))).isTrue();
        assertThat(send(actor, parent, "bind-recovered", null, List.of(id)).getResponse().getStatus()).isEqualTo(201);
        var response = mvc.perform(get("/attachments/{id}/content", id)
                .header("Authorization", "Bearer " + tokens.generateToken(actor)).header("X-Farm-Id", farm)
                .with(request -> { request.setRemoteAddr(ip); return request; })).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentAsByteArray()).containsExactly(png);
        assertThat(jdbc.queryForObject("SELECT writer_closed_at IS NULL FROM attachment_upload_attempts WHERE attachment_id=?", Boolean.class, id)).isTrue();
        assertThat(reserved(id)).isEqualTo(png.length);
        assertThatThrownBy(() -> asActor(() -> intents.cancel(caller(), id))).isInstanceOf(RuntimeException.class);
        recovery.runOnce(Instant.now().plusSeconds(3601));
        assertThat(state(id)).isEqualTo("BOUND"); assertThat(reserved(id)).isEqualTo(png.length);
        assertThat(storage.deletes.get()).isZero();
    }
}
