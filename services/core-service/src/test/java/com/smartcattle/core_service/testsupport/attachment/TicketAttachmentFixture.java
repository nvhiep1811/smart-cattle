package com.smartcattle.core_service.testsupport.attachment;

import com.smartcattle.core_service.domain.auth.entity.User;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

public abstract class TicketAttachmentFixture extends SupportAttachmentFixture {
    protected MvcResult createTicket(String key, String content, UUID draft, List<UUID> ids) throws Exception {
        var body=json.createObjectNode().put("title"," Help ").put("category","TECHNICAL").put("priority","NORMAL");
        if(content!=null) body.put("content",content);
        if(draft!=null) body.put("attachmentDraftId",draft.toString());
        if(ids!=null) body.set("attachmentIds",json.valueToTree(ids));
        return mvc.perform(post("/support-tickets").header("Authorization","Bearer "+tokens.generateToken(actor))
                .header("X-Farm-Id",farm).header("Idempotency-Key",key).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body)).with(request->{request.setRemoteAddr(ip);return request;})).andReturn();
    }
    protected UUID ticket() throws Exception {
        var result=createTicket(UUID.randomUUID().toString(),"Help",null,null);
        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        return UUID.fromString(data(result).path("id").asString());
    }
    protected MvcResult reply(User user,UUID ticket,String key,String content,List<UUID> ids) throws Exception {
        return postAs(user,(user==admin?"/admin":"")+"/support-tickets/"+ticket+"/messages",key,content,null,ids);
    }
    protected JsonNode ticketRead(User user, UUID ticket, boolean messages) throws Exception {
        var result=mvc.perform(get((user==admin?"/admin":"")+"/support-tickets/"+ticket+(messages?"/messages":""))
                .header("Authorization","Bearer "+tokens.generateToken(user)).header("X-Farm-Id",farm)
                .with(request->{request.setRemoteAddr(ip);return request;})).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        return messages?data(result).path("items"):data(result);
    }
    protected long ticketEmails(UUID ticket) {
        return jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE idempotency_key LIKE ?",Long.class,"support-ticket:"+ticket+":%");
    }
    @Override @AfterEach protected void cleanup() {
        dropFailure();
        transactions.executeWithoutResult(status->{
            if(existsTable("support_ticket_attachment_links")) jdbc.update("DELETE FROM support_ticket_attachment_links WHERE farm_id=?",farm);
            if(existsTable("attachment_bindings")) jdbc.update("DELETE FROM attachment_bindings WHERE farm_id=? AND purpose IN ('SUPPORT_TICKET_CREATE','SUPPORT_TICKET_MESSAGE')",farm);
            if(existsTable("support_ticket_draft_consumptions")) jdbc.update("DELETE FROM support_ticket_draft_consumptions WHERE farm_id=?",farm);
            jdbc.update("DELETE FROM email_outbox WHERE idempotency_key IN (SELECT idempotency_key FROM email_outbox e JOIN support_tickets t ON e.idempotency_key LIKE 'support-ticket:'||t.id||':%' WHERE t.farm_id=?)",farm);
            jdbc.update("DELETE FROM notifications WHERE farm_id=?",farm);
            jdbc.update("DELETE FROM notification_deliveries WHERE farm_id=?",farm);
            jdbc.update("DELETE FROM notification_events WHERE farm_id=?",farm);
            jdbc.update("DELETE FROM support_ticket_audit_logs WHERE farm_id=?",farm);
            jdbc.update("DELETE FROM support_ticket_messages WHERE ticket_id IN (SELECT id FROM support_tickets WHERE farm_id=?)",farm);
            // Parent-scoped unbound manifests must be removed by the superclass first.
        });
        // Clear unbound ticket FK references only by deleting fixture manifests through the normal cleanup.
        transactions.executeWithoutResult(status->{
            long held=jdbc.queryForObject("SELECT coalesce(sum(reserved_bytes),0) FROM attachments WHERE farm_id=? AND support_ticket_id IS NOT NULL",Long.class,farm);
            jdbc.update("UPDATE attachment_capacity SET reserved_bytes=reserved_bytes-? WHERE scope='GLOBAL'",held);
            jdbc.update("DELETE FROM attachment_command_receipts WHERE farm_id=?",farm);
            jdbc.update("DELETE FROM attachment_upload_attempts WHERE attachment_id IN (SELECT id FROM attachments WHERE farm_id=? AND support_ticket_id IS NOT NULL)",farm);
            jdbc.update("DELETE FROM attachments WHERE farm_id=? AND support_ticket_id IS NOT NULL",farm);
            jdbc.update("DELETE FROM support_tickets WHERE farm_id=?",farm);
        });
        super.cleanup();
    }
}
