package com.smartcattle.core_service.domain.attachment.internal;

import com.smartcattle.core_service.domain.attachment.spi.AttachmentMessageRow;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.config.properties.AttachmentProperties;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.AccessChannel;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.BindingTarget;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Scope;
import com.smartcattle.core_service.domain.communication.repository.FarmChatAttachmentRepository;
import com.smartcattle.core_service.domain.support.repository.SupportConversationAttachmentRepository;
import com.smartcattle.core_service.domain.support.repository.SupportTicketAttachmentRepository;
import com.smartcattle.core_service.domain.support.repository.SupportConversationRepository;
import com.smartcattle.core_service.domain.support.repository.SupportTicketRepository;
import com.smartcattle.core_service.domain.support.repository.SupportTicketWorkflowRepository;
import com.smartcattle.core_service.domain.support.attachment.SupportAttachmentAuthorizer;
import com.smartcattle.core_service.domain.support.attachment.SupportAttachmentLinks;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AttachmentOwnerSqlExtractionTest {
    private static final UUID FARM = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final UUID PARENT = UUID.randomUUID();
    private static final UUID MESSAGE = UUID.randomUUID();
    private static final UUID FILE = UUID.randomUUID();
    private static final UUID DRAFT = UUID.randomUUID();
    private final RecordingJdbc jdbc = new RecordingJdbc();

    @Test void chatMessageOwnershipKeepsFarmAndSenderParameters() {
        var target = new BindingTarget(FARM, Purpose.FARM_CHAT_MESSAGE, PARENT, MESSAGE);
        assertThat(new FarmChatAttachmentRepository(jdbc).ownsMessage(target, USER)).isTrue();
        assertThat(jdbc.sql).contains("JOIN farm_memberships s", "s.farm_id=?", "s.user_id=?");
        assertThat(jdbc.parameters).containsExactly(MESSAGE, PARENT, FARM, USER);
    }

    @Test void ticketDraftOwnershipRequiresOpeningMessageAndOriginalCreator() {
        var target = new BindingTarget(FARM, Purpose.SUPPORT_TICKET_MESSAGE, PARENT, MESSAGE);
        assertThat(new SupportTicketAttachmentRepository(jdbc).ownsMessage(target, USER, DRAFT)).isTrue();
        assertThat(jdbc.sql).contains("t.created_by=m.sender_user_id", "m.command_scope=?");
        assertThat(jdbc.parameters).containsExactly(MESSAGE, PARENT, FARM, USER, "OPENING", true);
    }

    @Test void conversationDraftOwnershipRequiresCreateMessageAndOpener() {
        var target = new BindingTarget(FARM, Purpose.SUPPORT_CONVERSATION_MESSAGE, PARENT, MESSAGE);
        assertThat(new SupportConversationAttachmentRepository(jdbc).ownsMessage(target, USER, DRAFT)).isTrue();
        assertThat(jdbc.sql).contains("c.opened_by=m.sender_user_id");
        assertThat(jdbc.parameters).containsExactly(MESSAGE, PARENT, FARM, USER, "CREATE", true);
    }

    @Test void ordinaryTicketLinkKeepsNullableDraftAndSourceTicket() {
        var target = new BindingTarget(FARM, Purpose.SUPPORT_TICKET_MESSAGE, PARENT, MESSAGE);
        new SupportTicketAttachmentRepository(jdbc).insertLink(target, USER, FILE, target.purpose(), null, 2);
        assertThat(jdbc.parameters).containsExactly(FILE, FARM, USER, "SUPPORT_TICKET_MESSAGE", PARENT,
                MESSAGE, "MESSAGE", PARENT, null, 2);
    }

    @Test void conversationCreateLinkKeepsDraftAndNoSourceConversation() {
        var target = new BindingTarget(FARM, Purpose.SUPPORT_CONVERSATION_MESSAGE, PARENT, MESSAGE);
        new SupportConversationAttachmentRepository(jdbc).insertLink(target, USER, FILE,
                Purpose.SUPPORT_CONVERSATION_CREATE, DRAFT, 0);
        assertThat(jdbc.parameters).containsExactly(FILE, FARM, USER, "SUPPORT_CONVERSATION_CREATE", PARENT,
                MESSAGE, "CREATE", null, DRAFT, 0);
    }

    @Test void ticketPageChecksLiveTenantScopeAndKeepsMessagesWithoutFiles() {
        jdbc.row = emptyMessageRow();
        var rows = new SupportTicketAttachmentRepository(jdbc)
                .messageRows(new Caller(USER, FARM, AccessChannel.TENANT), List.of(MESSAGE));
        assertThat(jdbc.sql).contains("t.farm_id=?", "t.created_by=?", "u.status='ACTIVE'", "f.status='ACTIVE'",
                "LEFT JOIN attachments", "ORDER BY m.id,l.position");
        assertThat(jdbc.parameters).containsExactly(MESSAGE, FARM, USER);
        assertThat(rows).containsExactly(new AttachmentMessageRow(MESSAGE, null, null, null, 0, null));
    }

    @Test void adminPageKeepsInactiveFarmHistoryReadableWithoutTenantPredicate() {
        new SupportTicketAttachmentRepository(jdbc).messageRows(new Caller(USER, null, AccessChannel.ADMIN), List.of(MESSAGE));
        assertThat(jdbc.sql).doesNotContain("t.created_by=?", "f.status='ACTIVE'");
        assertThat(jdbc.parameters).containsExactly(MESSAGE);
    }

    @Test void chatPageRetainsEnabledVerifiedNonPlatformParticipantChecks() {
        new FarmChatAttachmentRepository(jdbc).messageRows(new Caller(USER, FARM, AccessChannel.TENANT), List.of(MESSAGE));
        assertThat(jdbc.sql).contains("actor.enabled=true", "actor.email_verified=true", "actor.platform_role IS NULL",
                "u.status='ACTIVE'", "f.status='ACTIVE'", "c.status='ACTIVE'");
        assertThat(jdbc.parameters).containsExactly(MESSAGE, FARM, USER);
    }

    @Test void readyBindingStillUsesDatabaseTimeAndReportsZeroUpdatedRows() {
        jdbc.updateCount = 0;
        assertThat(new AttachmentRepository(jdbc).bindReady(FILE, FARM)).isZero();
        assertThat(jdbc.sql).contains("state='READY'", "expires_at>clock_timestamp()", "version=version+1");
        assertThat(jdbc.parameters).containsExactly(FILE, FARM);
    }

    @Test void draftConsumptionStillRequiresUnconsumedUnexpiredDraft() {
        new AttachmentRepository(jdbc).consumeDraft(DRAFT);
        assertThat(jdbc.sql).contains("consumed_at IS NULL", "expires_at>clock_timestamp()");
        assertThat(jdbc.parameters).containsExactly(DRAFT);
    }

    @Test void ticketReplayReadsImmutableLinksBeforeDraftAndWriteStatusChecks() {
        var properties = mock(AttachmentProperties.class);
        when(properties.enabled()).thenReturn(true);
        var authorizer = mock(AttachmentAuthorizer.class);
        var manifests = mock(AttachmentRepository.class);
        var tickets = mock(SupportTicketAttachmentRepository.class);
        var caller = new Caller(USER, FARM, AccessChannel.TENANT);
        var target = new BindingTarget(FARM, Purpose.SUPPORT_TICKET_MESSAGE, PARENT, MESSAGE);
        when(authorizer.lockSupportTicket(caller, PARENT)).thenReturn(new Scope(FARM, USER, target.purpose(), PARENT, null));
        when(tickets.ownsMessage(target, USER, DRAFT)).thenReturn(true);
        when(tickets.boundIds(target, DRAFT)).thenReturn(List.of(FILE));
        when(tickets.messageRows(caller, List.of(MESSAGE))).thenReturn(List.of(
                new AttachmentMessageRow(MESSAGE, FILE, "proof.jpg", "image/jpeg", 42, "BOUND")));
        var result = new TicketAttachmentBindings(properties, authorizer, manifests, ticketMessages(tickets))
                .bind(caller, target, DRAFT, List.of(FILE));
        assertThat(result).hasSize(1);
        assertThat(result.getFirst().id()).isEqualTo(FILE);
        verify(authorizer, never()).authorizeIntent(any(), any());
        verifyNoInteractions(manifests);
    }

    @Test void ticketReadRejectsMissingResourceEvenWhenOtherResourceIsAuthorized() {
        var authorizer = mock(AttachmentAuthorizer.class);
        var tickets = mock(SupportTicketAttachmentRepository.class);
        var caller = new Caller(USER, FARM, AccessChannel.TENANT);
        when(tickets.messageRows(caller, List.of(MESSAGE))).thenReturn(List.of());
        var bindings = new TicketAttachmentBindings(mock(AttachmentProperties.class), authorizer,
                mock(AttachmentRepository.class), ticketMessages(tickets));
        assertThatThrownBy(() -> bindings.files(caller, List.of(MESSAGE))).isInstanceOf(AppException.class);
    }

    @Test void publicBindingBoundaryStillRequiresExistingMessageTransaction() throws Exception {
        assertThat(AttachmentBindingService.class.getMethod("bind", Caller.class, BindingTarget.class, List.class)
                .getAnnotation(Transactional.class).propagation()).isEqualTo(Propagation.MANDATORY);
        assertThat(AttachmentBindingService.class.getMethod("bindDraft", Caller.class, BindingTarget.class, UUID.class, List.class)
                .getAnnotation(Transactional.class).propagation()).isEqualTo(Propagation.MANDATORY);
    }

    private AttachmentMessageRegistry ticketMessages(SupportTicketAttachmentRepository tickets) {
        var conversations=mock(SupportConversationAttachmentRepository.class);
        var messages=mock(AttachmentMessageRegistry.class);
        when(messages.access(Purpose.SUPPORT_TICKET_MESSAGE)).thenReturn(new SupportAttachmentAuthorizer(
                mock(SupportConversationRepository.class),mock(SupportTicketRepository.class),
                mock(SupportTicketWorkflowRepository.class),conversations,tickets));
        when(messages.links(Purpose.SUPPORT_TICKET_MESSAGE)).thenReturn(new SupportAttachmentLinks(conversations,tickets));
        return messages;
    }

    private ResultSet emptyMessageRow() {
        var row = mock(ResultSet.class);
        try { when(row.getObject("resource_id", UUID.class)).thenReturn(MESSAGE); }
        catch (SQLException error) { throw new AssertionError(error); }
        return row;
    }

    private static class RecordingJdbc extends JdbcTemplate {
        String sql;
        List<Object> parameters;
        ResultSet row;
        int updateCount = 1;
        private void capture(String sql, Object... parameters) {
            this.sql = sql;
            this.parameters = Arrays.asList(parameters);
        }
        @Override public <T> T queryForObject(String sql, Class<T> type, Object... parameters) {
            capture(sql, parameters);
            return type.cast(Boolean.TRUE);
        }
        @Override public <T> List<T> query(String sql, RowMapper<T> mapper, Object... parameters) {
            capture(sql, parameters);
            if (row == null) return List.of();
            try { return List.of(mapper.mapRow(row, 0)); }
            catch (SQLException error) { throw new AssertionError(error); }
        }
        @Override public int update(String sql, Object... parameters) {
            capture(sql, parameters);
            return updateCount;
        }
    }
}
