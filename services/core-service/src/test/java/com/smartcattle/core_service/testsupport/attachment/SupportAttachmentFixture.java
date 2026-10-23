package com.smartcattle.core_service.testsupport.attachment;

import com.smartcattle.core_service.testsupport.attachment.AttachmentProcessingFixtures;
import com.smartcattle.core_service.testsupport.attachment.AttachmentProcessingFixtures.FixtureScanner;
import com.smartcattle.core_service.testsupport.attachment.AttachmentProcessingFixtures.FixtureValidation;
import com.smartcattle.core_service.testsupport.attachment.AttachmentProcessingFixtures.ProcessingConfig;

import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.DraftRequest;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.IntentRequest;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.AccessChannel;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentBindingService;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentProcessingService;
import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@AutoConfigureMockMvc
@Import(AttachmentProcessingFixtures.ProcessingConfig.class)
public abstract class SupportAttachmentFixture extends AttachmentStorageFixture {
    @Autowired protected MockMvc mvc;
    @Autowired protected JwtService tokens;
    @Autowired protected ObjectMapper json;
    @Autowired protected AttachmentProcessingService processing;
    @Autowired protected AttachmentBindingService bindings;
    @Autowired protected TransactionTemplate transactions;
    @Autowired protected AttachmentProcessingFixtures.FixtureScanner scanner;
    @Autowired protected AttachmentProcessingFixtures.FixtureValidation validation;
    protected User admin;
    protected User other;
    protected String ip;

    @BeforeEach protected void supportFixture() {
        scanner.reset(); validation.unavailable=false;
        admin=users.saveAndFlush(User.builder().username("attachment_support_"+UUID.randomUUID())
                .email(UUID.randomUUID()+"@example.test").password("unused")
                .platformRole(PlatformRole.SUPER_ADMIN).build());
        other=users.saveAndFlush(User.builder().username("attachment_other_"+UUID.randomUUID())
                .email(UUID.randomUUID()+"@example.test").password("unused").build());
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FIELD_WORKER','ACTIVE')",
                UUID.randomUUID(),farm,other.getId());
        ip="attachment_support_"+UUID.randomUUID();
    }
    protected UUID draft(Purpose purpose) {
        return asActor(()->intents.createDraft(caller(),UUID.randomUUID().toString(),new DraftRequest(purpose)).id());
    }
    protected UUID ready(Purpose purpose,UUID parentId,UUID draftId) throws Exception {
        return ready(actor,purpose,parentId,draftId);
    }
    protected UUID ready(User user,Purpose purpose,UUID parentId,UUID draftId) throws Exception {
        var bytes=new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(3,2,BufferedImage.TYPE_INT_RGB),"png",bytes);
        byte[] png=bytes.toByteArray();
        Caller uploader=new Caller(user.getId(),farm,user==admin?AccessChannel.ADMIN:AccessChannel.TENANT);
        UUID id=asUser(user,()->intents.create(uploader,UUID.randomUUID().toString(),new IntentRequest(
                purpose,parentId,draftId,"fixture.png","image/png",png.length)).id());
        asUser(user,()->uploads.upload(uploader,id,"image/png",new ByteArrayInputStream(png)));
        assertThat(processing.process(id,attempt(id),jdbc.queryForObject("SELECT version FROM attachments WHERE id=?",Long.class,id))).isTrue();
        return id;
    }
    protected <T> T asUser(User user,Supplier<T> action) {
        return asActor(()->{
            SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user,null,List.of()));
            return action.get();
        });
    }
    protected MvcResult create(String key,String content,UUID draft,List<UUID> ids) throws Exception {
        return postAs(actor,"/support-conversations",key,content,draft,ids);
    }
    protected MvcResult send(User user,UUID conversation,String key,String content,List<UUID> ids) throws Exception {
        return postAs(user,(user==admin?"/admin":"")+"/support-conversations/"+conversation+"/messages",key,content,null,ids);
    }
    protected MvcResult postAs(User user,String path,String key,String content,UUID draft,List<UUID> ids) throws Exception {
        var body=json.createObjectNode();
        if(content!=null) body.put("content",content);
        if(draft!=null) body.put("attachmentDraftId",draft.toString());
        if(ids!=null) body.set("attachmentIds",json.valueToTree(ids));
        return mvc.perform(post(path).header("Authorization","Bearer "+tokens.generateToken(user))
                .header("X-Farm-Id",farm).header("Idempotency-Key",key)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body))
                .with(request->{request.setRemoteAddr(ip);return request;})).andReturn();
    }
    protected JsonNode data(MvcResult result) throws Exception { return json.readTree(result.getResponse().getContentAsString()).path("data"); }
    protected JsonNode messages(User user,UUID conversation) throws Exception {
        var result=mvc.perform(get((user==admin?"/admin":"")+"/support-conversations/{id}/messages",conversation)
                .header("Authorization","Bearer "+tokens.generateToken(user)).header("X-Farm-Id",farm)
                .with(request->{request.setRemoteAddr(ip);return request;})).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        return data(result).path("items");
    }
    protected boolean existsTable(String table) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM information_schema.tables WHERE table_schema=current_schema() AND table_name=?)",Boolean.class,table));
    }
    @Override @AfterEach protected void cleanup() {
        dropFailure();
        transactions.executeWithoutResult(status->{
            if(existsTable("support_conversation_attachment_links")) jdbc.update("DELETE FROM support_conversation_attachment_links WHERE farm_id=?",farm);
            if(existsTable("attachment_bindings")) jdbc.update("DELETE FROM attachment_bindings WHERE farm_id=?",farm);
            if(existsTable("support_conversation_draft_consumptions")) jdbc.update("DELETE FROM support_conversation_draft_consumptions WHERE farm_id=?",farm);
            long held=jdbc.queryForObject("SELECT coalesce(sum(reserved_bytes),0) FROM attachments WHERE farm_id=?",Long.class,farm);
            jdbc.update("UPDATE attachment_capacity SET reserved_bytes=reserved_bytes-? WHERE scope='GLOBAL'",held);
            jdbc.update("DELETE FROM attachment_command_receipts WHERE farm_id=?",farm);
            jdbc.update("DELETE FROM attachment_upload_attempts WHERE farm_id=?",farm);
            jdbc.update("DELETE FROM attachments WHERE farm_id=?",farm);
            jdbc.update("DELETE FROM attachment_drafts WHERE farm_id=?",farm);
            jdbc.update("DELETE FROM attachment_capacity WHERE farm_id=?",farm);
            jdbc.update("DELETE FROM support_messages WHERE conversation_id IN (SELECT id FROM support_conversations WHERE farm_id=?)",farm);
            jdbc.update("DELETE FROM cattle_command_receipts WHERE farm_id=?",farm);
            jdbc.update("DELETE FROM support_conversations WHERE farm_id=?",farm);
            jdbc.update("DELETE FROM farm_memberships WHERE farm_id=?",farm);
            jdbc.update("DELETE FROM farms WHERE id=?",farm);
            if(admin!=null) users.deleteById(admin.getId());
            if(other!=null) users.deleteById(other.getId());
            if(actor!=null) users.deleteById(actor.getId());
        }); storage.reset();
    }
}
