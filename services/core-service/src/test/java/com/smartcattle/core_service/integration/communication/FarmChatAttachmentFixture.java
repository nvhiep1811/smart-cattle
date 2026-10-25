package com.smartcattle.core_service.integration.communication;

import com.smartcattle.core_service.testsupport.attachment.AttachmentProcessingFixtures;
import com.smartcattle.core_service.testsupport.attachment.AttachmentProcessingFixtures.FixtureScanner;
import com.smartcattle.core_service.testsupport.attachment.AttachmentProcessingFixtures.FixtureValidation;
import com.smartcattle.core_service.testsupport.attachment.AttachmentProcessingFixtures.ProcessingConfig;
import com.smartcattle.core_service.testsupport.attachment.AttachmentStorageFixture;

import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.IntentRequest;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentProcessingService;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.domain.communication.dto.FarmChatDtos.ConversationType;
import com.smartcattle.core_service.domain.communication.dto.FarmChatDtos.CreateConversationRequest;
import com.smartcattle.core_service.domain.communication.service.FarmChatService;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@AutoConfigureMockMvc
@Import(AttachmentProcessingFixtures.ProcessingConfig.class)
abstract class FarmChatAttachmentFixture extends AttachmentStorageFixture {
    @Autowired MockMvc mvc;
    @Autowired JwtService tokens;
    @Autowired ObjectMapper json;
    @Autowired FarmChatService chat;
    @Autowired AttachmentProcessingService processing;
    @Autowired TransactionTemplate transactions;
    @Autowired AttachmentProcessingFixtures.FixtureScanner scanner;
    @Autowired AttachmentProcessingFixtures.FixtureValidation validation;
    User worker;
    UUID workerMembership;
    UUID conversation;
    String ip;

    @BeforeEach void chatFixture() {
        scanner.reset(); validation.unavailable=false;
        worker=users.saveAndFlush(User.builder().username("attachment_chat_"+UUID.randomUUID())
                .email(UUID.randomUUID()+"@example.test").password("unused").build());
        workerMembership=UUID.randomUUID();
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FIELD_WORKER','ACTIVE')",
                workerMembership,farm,worker.getId());
        conversation=newConversation(); ip="attachment_chat_"+UUID.randomUUID();
    }

    UUID newConversation() {
        return asActor(()->chat.create(farm,UUID.randomUUID().toString(),
                new CreateConversationRequest(ConversationType.GROUP,"Attachment fixture",List.of(workerMembership),null)).id());
    }

    UUID ready() throws Exception {
        var bytes=new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(3,2,BufferedImage.TYPE_INT_RGB),"png",bytes);
        byte[] png=bytes.toByteArray();
        UUID id=asActor(()->intents.create(caller(),UUID.randomUUID().toString(),new IntentRequest(
                Purpose.FARM_CHAT_MESSAGE,conversation,null,"fixture.png","image/png",png.length)).id());
        asActor(()->uploads.upload(caller(),id,"image/png",new ByteArrayInputStream(png)));
        assertThat(processing.process(id,attempt(id),jdbc.queryForObject("SELECT version FROM attachments WHERE id=?",Long.class,id))).isTrue();
        return id;
    }

    MvcResult send(String key,String content,List<UUID> ids) throws Exception { return sendTo(conversation,key,content,ids); }
    MvcResult sendTo(UUID parentId,String key,String content,List<UUID> ids) throws Exception {
        var body=json.createObjectNode();
        if(content!=null) body.put("content",content);
        if(ids!=null) body.set("attachmentIds",json.valueToTree(ids));
        return mvc.perform(post("/farm-chat/conversations/{id}/messages",parentId)
                .header("Authorization","Bearer "+tokens.generateToken(actor)).header("X-Farm-Id",farm)
                .header("Idempotency-Key",key).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body))
                .with(request->{request.setRemoteAddr(ip);return request;})).andReturn();
    }
    JsonNode data(MvcResult result) throws Exception { return json.readTree(result.getResponse().getContentAsString()).path("data"); }
    long sequence() { return jdbc.queryForObject("SELECT last_sequence FROM farm_chat_conversations WHERE id=?",Long.class,conversation); }
    boolean existsTable(String table) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM information_schema.tables WHERE table_schema=current_schema() AND table_name=?)",Boolean.class,table));
    }

    @Override @AfterEach protected void cleanup() {
        dropFailure();
        transactions.executeWithoutResult(status->{
            if(existsTable("farm_chat_attachment_links")) jdbc.update("DELETE FROM farm_chat_attachment_links WHERE farm_id=?",farm);
            if(existsTable("attachment_bindings")) jdbc.update("DELETE FROM attachment_bindings WHERE farm_id=?",farm);
            long held=jdbc.queryForObject("SELECT coalesce(sum(reserved_bytes),0) FROM attachments WHERE farm_id=?",Long.class,farm);
            jdbc.update("UPDATE attachment_capacity SET reserved_bytes=reserved_bytes-? WHERE scope='GLOBAL'",held);
            jdbc.update("DELETE FROM attachment_command_receipts WHERE farm_id=?",farm);
            jdbc.update("DELETE FROM attachment_upload_attempts WHERE farm_id=?",farm);
            jdbc.update("DELETE FROM attachments WHERE farm_id=?",farm);
            jdbc.update("DELETE FROM attachment_drafts WHERE farm_id=?",farm);
            jdbc.update("DELETE FROM attachment_capacity WHERE farm_id=?",farm);
            jdbc.update("DELETE FROM farm_chat_messages WHERE conversation_id IN (SELECT id FROM farm_chat_conversations WHERE farm_id=?)",farm);
            jdbc.update("DELETE FROM farm_chat_members WHERE conversation_id IN (SELECT id FROM farm_chat_conversations WHERE farm_id=?)",farm);
            jdbc.update("DELETE FROM farm_chat_conversations WHERE farm_id=?",farm);
            jdbc.update("DELETE FROM cattle_command_receipts WHERE farm_id=?",farm);
            jdbc.update("DELETE FROM support_conversations WHERE id=?",parent);
            jdbc.update("DELETE FROM farm_memberships WHERE farm_id=?",farm);
            jdbc.update("DELETE FROM farms WHERE id=?",farm);
            if(worker!=null) users.deleteById(worker.getId());
            if(actor!=null) users.deleteById(actor.getId());
        }); storage.reset();
    }
}
