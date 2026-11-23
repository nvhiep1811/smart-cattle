package com.smartcattle.core_service.integration.support;

import com.smartcattle.core_service.testsupport.attachment.TicketAttachmentFixture;

import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;
import static org.assertj.core.api.Assertions.assertThat;

class TicketAttachmentIntegrationTest extends TicketAttachmentFixture {
    @Test void openingConsumesDraftAndReplaysWithoutSendingEmailAgain() throws Exception {
        // A positive receipt/replay case requires current mailbox possession, not just an email string.
        jdbc.update("UPDATE users SET email_verified=true WHERE id=?",actor.getId());
        jdbc.update("INSERT INTO account_mailbox_proofs(user_id,normalized_email,provenance) "
                +"SELECT id,lower(btrim(email)),'REGISTRATION' FROM users WHERE id=?",actor.getId());
        UUID draft=draft(Purpose.SUPPORT_TICKET_CREATE), file=ready(Purpose.SUPPORT_TICKET_CREATE,null,draft);
        var first=createTicket("opening"," Help ",draft,List.of(file));
        assertThat(first.getResponse().getStatus()).isEqualTo(201);
        assertThat(data(first).path("attachments").size()).isEqualTo(1);
        UUID ticket=UUID.fromString(data(first).path("id").asString());
        var opening=ticketRead(actor,ticket,true);
        assertThat(opening.size()).isEqualTo(1);
        assertThat(opening.get(0).path("sequence").asLong()).isZero();
        assertThat(opening.get(0).path("content").asString()).isEqualTo("Help");
        assertThat(opening.get(0).path("attachments")).isEqualTo(data(first).path("attachments"));
        var adminOpening=data(first).path("attachments").deepCopy();
        ((ObjectNode)adminOpening.get(0)).put("downloadPath","/api/v1/admin/attachments/"+file+"/content");
        assertThat(ticketRead(admin,ticket,false).path("attachments")).isEqualTo(adminOpening);
        assertThat(state(file)).isEqualTo("BOUND");
        assertThat(jdbc.queryForObject("SELECT consumed_at IS NOT NULL FROM attachment_drafts WHERE id=?",Boolean.class,draft)).isTrue();
        long emailCount=ticketEmails(ticket);
        assertThat(emailCount).isPositive();
        assertThat(data(createTicket("opening","Help",draft,List.of(file)))).isEqualTo(data(first));
        assertThat(ticketEmails(ticket)).isEqualTo(emailCount);
        assertThat(ticketRead(actor,ticket,true).size()).isEqualTo(1);
        assertThat(createTicket("opening","Different",draft,List.of(file)).getResponse().getStatus()).isEqualTo(409);
        assertThat(createTicket("second-parent","Help",draft,List.of(file)).getResponse().getStatus()).isEqualTo(409);
        // Opening and reply keys are distinct command scopes; version/reply sequence remain unchanged.
        var reply=reply(actor,ticket,"opening","Help",null);
        assertThat(reply.getResponse().getStatus()).isEqualTo(201);
        assertThat(data(reply).path("sequence").asLong()).isEqualTo(1);
    }
    @Test void createStillRequiresTextAndOwnedMatchingDraft() throws Exception {
        UUID draft=draft(Purpose.SUPPORT_TICKET_CREATE), file=ready(Purpose.SUPPORT_TICKET_CREATE,null,draft);
        assertThat(createTicket("blank"," ",draft,List.of(file)).getResponse().getStatus()).isEqualTo(400);
        assertThat(createTicket("missing",null,draft,List.of(file)).getResponse().getStatus()).isEqualTo(400);
        assertThat(createTicket("no-draft","Help",null,List.of(file)).getResponse().getStatus()).isEqualTo(400);
        UUID wrong=draft(Purpose.SUPPORT_CONVERSATION_CREATE), wrongFile=ready(Purpose.SUPPORT_CONVERSATION_CREATE,null,wrong);
        assertThat(createTicket("wrong","Help",wrong,List.of(wrongFile)).getResponse().getStatus()).isIn(400,404);
        assertThat(state(file)).isEqualTo("READY");
    }
    @Test void legacyCanonicalAndTextOnlyHistoryRemainUnchanged() throws Exception {
        String body="{\"title\":\"Help\",\"content\":\"Help\",\"category\":\"TECHNICAL\",\"priority\":\"NORMAL\"}";
        String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body.getBytes(StandardCharsets.UTF_8)));
        var first=createTicket("legacy"," Help ",null,null);
        assertThat(first.getResponse().getStatus()).isEqualTo(201);
        assertThat(jdbc.queryForObject("SELECT request_hash FROM cattle_command_receipts WHERE farm_id=? AND command_key='legacy'",String.class,farm)).isEqualTo(hash);
        assertThat(data(createTicket("legacy","Help",null,List.of()))).isEqualTo(data(first));
        UUID ticket=UUID.fromString(data(first).path("id").asString());
        assertThat(ticketRead(actor,ticket,true).size()).isZero();
        assertThat(data(first).path("attachments").isArray()).isTrue();
    }
    @Test void fileOnlyReplyOrderedReplayAndResourceIsolation() throws Exception {
        UUID ticket=ticket(), a=ready(Purpose.SUPPORT_TICKET_MESSAGE,ticket,null), b=ready(Purpose.SUPPORT_TICKET_MESSAGE,ticket,null);
        var first=reply(actor,ticket,"files",null,List.of(b,a));
        assertThat(first.getResponse().getStatus()).isEqualTo(201);
        assertThat(data(first).path("content").asString()).isEmpty();
        assertThat(data(first).path("attachments").size()).isEqualTo(2);
        assertThat(data(first).path("attachments").get(0).path("id").asString()).isEqualTo(b.toString());
        assertThat(data(reply(actor,ticket,"files",null,List.of(b,a)))).isEqualTo(data(first));
        assertThat(reply(actor,ticket,"files",null,List.of(a,b)).getResponse().getStatus()).isEqualTo(409);
        assertThat(reply(actor,ticket,"empty",null,List.of()).getResponse().getStatus()).isEqualTo(400);
        assertThat(reply(actor,ticket,"duplicates","Text",List.of(a,a)).getResponse().getStatus()).isEqualTo(400);
        assertThat(reply(actor,ticket(),"foreign","Text",List.of(a)).getResponse().getStatus()).isEqualTo(404);
        var tenantMessages=ticketRead(actor,ticket,true);
        var adminMessages=tenantMessages.deepCopy();
        ((ObjectNode)adminMessages.get(0).path("attachments").get(0)).put("downloadPath","/api/v1/admin/attachments/"+b+"/content");
        ((ObjectNode)adminMessages.get(0).path("attachments").get(1)).put("downloadPath","/api/v1/admin/attachments/"+a+"/content");
        assertThat(ticketRead(admin,ticket,true)).isEqualTo(adminMessages);
    }
    @Test void adminReplyPublishesOnceAndClosedOrResolvedDoesNotBypassRules() throws Exception {
        UUID ticket=ticket(), file=ready(admin,Purpose.SUPPORT_TICKET_MESSAGE,ticket,null);
        long emails=ticketEmails(ticket);
        var first=reply(admin,ticket,"admin",null,List.of(file));
        assertThat(first.getResponse().getStatus()).isEqualTo(201);
        assertThat(ticketEmails(ticket)).isEqualTo(emails); // No personal EMAIL opt-in/proof in this fixture.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications WHERE farm_id=?",Long.class,farm)).isEqualTo(1);
        UUID memberFile=ready(Purpose.SUPPORT_TICKET_MESSAGE,ticket,null);
        jdbc.update("UPDATE support_tickets SET status='RESOLVED' WHERE id=?",ticket);
        assertThat(reply(actor,ticket,"resolved",null,List.of(memberFile)).getResponse().getStatus()).isEqualTo(409);
        jdbc.update("UPDATE support_tickets SET status='CLOSED' WHERE id=?",ticket);
        assertThat(reply(admin,ticket,"closed","Text",List.of(memberFile)).getResponse().getStatus()).isEqualTo(409);
        assertThat(data(reply(admin,ticket,"admin",null,List.of(file)))).isEqualTo(data(first));
        assertThat(ticketEmails(ticket)).isEqualTo(emails);
        assertThat(state(memberFile)).isEqualTo("READY");
    }
    @Test void revokedMembershipCannotReplayOpeningOrReply() throws Exception {
        UUID draft=draft(Purpose.SUPPORT_TICKET_CREATE), file=ready(Purpose.SUPPORT_TICKET_CREATE,null,draft);
        var first=createTicket("opening","Help",draft,List.of(file));
        UUID ticket=UUID.fromString(data(first).path("id").asString());
        UUID replyFile=ready(Purpose.SUPPORT_TICKET_MESSAGE,ticket,null);
        assertThat(reply(actor,ticket,"reply","Text",List.of(replyFile)).getResponse().getStatus()).isEqualTo(201);
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=?",farm);
        assertThat(createTicket("opening","Help",draft,List.of(file)).getResponse().getStatus()).isEqualTo(403);
        assertThat(reply(actor,ticket,"reply","Text",List.of(replyFile)).getResponse().getStatus()).isEqualTo(403);
    }
    @Test void partialBindingAndReceiptFailureRollbackDraftParentAndEmail() throws Exception {
        UUID draft=draft(Purpose.SUPPORT_TICKET_CREATE), a=ready(Purpose.SUPPORT_TICKET_CREATE,null,draft), b=ready(Purpose.SUPPORT_TICKET_CREATE,null,draft);
        failDb("cattle_command_receipts","INSERT","NEW.farm_id='"+farm+"'::uuid");
        assertThat(createTicket("rollback","Help",draft,List.of(a,b)).getResponse().getStatus()).isEqualTo(500);
        assertThat(state(a)).isEqualTo("READY"); assertThat(state(b)).isEqualTo("READY");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_tickets WHERE farm_id=?",Long.class,farm)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE recipient=?",Long.class,actor.getEmail())).isZero();
        assertThat(jdbc.queryForObject("SELECT consumed_at IS NULL FROM attachment_drafts WHERE id=?",Boolean.class,draft)).isTrue();
        dropFailure();
        assertThat(createTicket("rollback","Help",draft,List.of(a,b)).getResponse().getStatus()).isEqualTo(201);
    }
}
