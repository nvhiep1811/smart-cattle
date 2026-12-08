package com.smartcattle.core_service.integration.operations.vaccination;

import com.smartcattle.core_service.testsupport.attachment.AttachmentStorageFixture;

import com.smartcattle.core_service.testsupport.attachment.AttachmentProcessingFixtures;
import com.smartcattle.core_service.testsupport.attachment.AttachmentProcessingFixtures.FixtureScanner;
import com.smartcattle.core_service.testsupport.attachment.AttachmentProcessingFixtures.FixtureValidation;
import com.smartcattle.core_service.testsupport.attachment.AttachmentProcessingFixtures.ProcessingConfig;
import com.smartcattle.core_service.testsupport.attachment.AttachmentStorageFixture.FakeStorage;
import com.smartcattle.core_service.testsupport.attachment.AttachmentStorageFixture.StorageConfig;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentProcessingService;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"app.attachments.enabled=true", "app.attachments.storage-max-bytes=4294967296",
        "app.attachments.farm-storage-max-bytes=1073741824"})
@Import({AttachmentStorageFixture.StorageConfig.class, AttachmentProcessingFixtures.ProcessingConfig.class})
abstract class VaccinationEvidenceFixture extends VaccineLedgerFixture {
    @Autowired AttachmentProcessingService processing;
    @Autowired AttachmentStorageFixture.FakeStorage storage;
    @Autowired AttachmentProcessingFixtures.FixtureScanner scanner;
    @Autowired AttachmentProcessingFixtures.FixtureValidation validation;
    @BeforeEach void resetEvidencePorts() {storage.reset(); scanner.reset(); validation.unavailable=false;}
    @Override MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder request,Actor actor) {
        return super.as(request,actor).with(http->{http.setRemoteAddr("vaccination_evidence_"+actor.user());return http;});
    }
    UUID upload(Actor actor, UUID session, boolean ready) throws Exception {
        return upload(actor,session,"VACCINATION_EVIDENCE",ready);
    }
    UUID upload(Actor actor,UUID parent,String purpose,boolean ready) throws Exception {
        var output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(3,2,BufferedImage.TYPE_INT_RGB),"png",output);
        byte[] bytes=output.toByteArray();
        UUID file=UUID.fromString(write(actor,"/attachments/uploads",Map.of("purpose",purpose,
                "parentId",parent,"fileName","fixture.png","declaredMediaType","image/png","expectedBytes",bytes.length),201).path("id").asText());
        mvc.perform(as(put("/attachments/{id}/content",file),actor).contentType("image/png").content(bytes))
                .andExpect(status().isAccepted());
        if(ready) {
            UUID attempt=jdbc.queryForObject("SELECT id FROM attachment_upload_attempts WHERE attachment_id=?",UUID.class,file);
            assertThat(processing.process(file,attempt,jdbc.queryForObject("SELECT version FROM attachments WHERE id=?",Long.class,file))).isTrue();
        }
        return file;
    }
    Map<String,Object> evidence(Actor actor, UUID session, UUID file, String kind) throws Exception {
        return Map.of("expectedVersion",version(actor,session),"kind",kind,"captureSource","IN_APP_CAMERA",
                "clientCaptureId",UUID.randomUUID().toString(),"attachmentIds",List.of(file));
    }
}
