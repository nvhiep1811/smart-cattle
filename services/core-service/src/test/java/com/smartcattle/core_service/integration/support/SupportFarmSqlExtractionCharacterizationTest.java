package com.smartcattle.core_service.integration.support;

import com.smartcattle.core_service.domain.support.SupportTicketPolicy;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentBindingService;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.FileSummary;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.AccessChannel;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.State;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.api.AuthenticatedSessionOrigins;
import com.smartcattle.core_service.domain.auth.api.AuthenticationOrigin;
import com.smartcattle.core_service.domain.auth.api.VerifiedMailboxes;
import com.smartcattle.core_service.domain.farm.dto.FarmDto;
import com.smartcattle.core_service.domain.farm.entity.Farm;
import com.smartcattle.core_service.domain.farm.entity.FarmMembership;
import com.smartcattle.core_service.domain.farm.repository.FarmListingQueryRepository;
import com.smartcattle.core_service.domain.farm.service.FarmListingService;
import com.smartcattle.core_service.domain.support.service.SupportTicketAttachmentService;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Category;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Detail;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Priority;
import com.smartcattle.core_service.domain.support.dto.SupportTicketDtos.Status;
import com.smartcattle.core_service.domain.support.service.SupportTicketEmailPublisher;
import com.smartcattle.core_service.domain.support.repository.SupportTicketRepository;
import com.smartcattle.core_service.domain.support.repository.SupportTicketWorkflowRepository;
import com.smartcattle.core_service.integration.email.EmailOutboxService;
import com.smartcattle.core_service.integration.email.EmailProperties;
import com.smartcattle.core_service.integration.email.EmailTemplate;
import com.smartcattle.core_service.integration.email.EmailTemplateRequest;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/** Exercises real services and SQL row mappers; only external boundaries are doubled. */
class SupportFarmSqlExtractionCharacterizationTest {
    private static final UUID TICKET = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID USER = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID FARM = UUID.fromString("00000000-0000-0000-0000-000000000003");
    private static final String OPENING_SQL = "SELECT id FROM support_ticket_messages WHERE ticket_id=? AND command_scope='OPENING' AND sequence=0";
    private static final String EMAIL_SQL = """
            SELECT u.id FROM support_tickets t JOIN users u ON u.id=t.created_by
            WHERE t.id=? AND u.enabled=true
            """;
    private static final String FARM_FROM = " FROM farm_memberships m JOIN farms f ON f.id=m.farm_id JOIN users u ON u.id=m.user_id"
            + " WHERE m.user_id=? AND m.status='ACTIVE' AND f.status='ACTIVE' AND u.enabled=true AND u.token_version=?"
            + " AND (m.required_after_authentication_generation IS NULL OR m.required_after_authentication_generation<?)";
    private final RecordingJdbc jdbc = new RecordingJdbc();

    @AfterEach void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test void servicesDoNotOwnJdbcDependencies() {
        for (Class<?> service : List.of(SupportTicketAttachmentService.class, SupportTicketEmailPublisher.class, FarmListingService.class)) {
            assertThat(Arrays.stream(service.getDeclaredFields()).anyMatch(field -> JdbcTemplate.class.isAssignableFrom(field.getType())))
                    .as(service.getSimpleName() + " must delegate SQL to a repository").isFalse();
        }
    }

    @Test void transactionBoundariesRemainOnServices() throws Exception {
        assertThat(SupportTicketAttachmentService.class.getMethod("detail", Detail.class, Caller.class)
                .getAnnotation(Transactional.class).propagation()).isEqualTo(Propagation.MANDATORY);
        assertThat(SupportTicketEmailPublisher.class.getMethod("created", UUID.class)
                .getAnnotation(Transactional.class).propagation()).isEqualTo(Propagation.MANDATORY);
        assertThat(FarmListingService.class.getMethod("list", int.class, int.class)
                .getAnnotation(Transactional.class).readOnly()).isTrue();
    }

    @Test void detailSelectsOpeningFilesAndPreservesAllTicketFields() {
        UUID opening = UUID.randomUUID();
        jdbc.rows = List.of(opening);
        Caller caller = new Caller(USER, FARM, AccessChannel.TENANT);
        AttachmentBindingService bindings = mock(AttachmentBindingService.class);
        FileSummary file = new FileSummary(UUID.randomUUID(), "opening.png", "image/png", 12, State.BOUND, "/api/v1/attachments/file/content");
        when(bindings.listForResources(caller, Purpose.SUPPORT_TICKET_MESSAGE, List.of(opening)))
                .thenReturn(Map.of(opening, List.of(file)));

        Detail result = new SupportTicketAttachmentService(new SupportTicketWorkflowRepository(jdbc), bindings).detail(ticket(), caller);

        assertThat(result).isEqualTo(ticket().withAttachments(List.of(file)));
        assertThat(jdbc.calls).containsExactly(new QueryCall(OPENING_SQL, List.of(TICKET)));
    }

    @Test void textOnlyDetailStillRevalidatesLiveActorAccess() {
        Caller caller = new Caller(USER, FARM, AccessChannel.ADMIN);
        AttachmentBindingService bindings = mock(AttachmentBindingService.class);
        when(bindings.listForResources(caller, Purpose.SUPPORT_TICKET_MESSAGE, List.of())).thenReturn(Map.of());
        SupportTicketAttachmentService service = new SupportTicketAttachmentService(new SupportTicketWorkflowRepository(jdbc), bindings);
        assertThat(service.detail(ticket(), caller)).isEqualTo(ticket());
        verify(bindings).listForResources(caller, Purpose.SUPPORT_TICKET_MESSAGE, List.of());

        when(bindings.listForResources(caller, Purpose.SUPPORT_TICKET_MESSAGE, List.of()))
                .thenThrow(new AppException(ErrorCode.FORBIDDEN));
        assertThatThrownBy(() -> service.detail(ticket(), caller)).isInstanceOf(AppException.class)
                .satisfies(error -> assertThat(((AppException) error).getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
    }

    @Test void creationPreservesOnlyTransactionalReceiptAndPlatformRoutingEmails() {
        jdbc.rows = List.of(USER);
        VerifiedMailboxes mailboxes = mock(VerifiedMailboxes.class);
        when(mailboxes.current(USER)).thenReturn(Optional.of("creator@example.test"));
        EmailOutboxService outbox = mock(EmailOutboxService.class);
        SupportTicketEmailPublisher service = new SupportTicketEmailPublisher(new SupportTicketRepository(jdbc, new SupportTicketPolicy(3, 5, java.time.Duration.ofHours(72), "Asia/Ho_Chi_Minh")), outbox, emailProperties("support@example.test"), mailboxes);
        service.created(TICKET);

        ArgumentCaptor<String> keys = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<EmailTemplateRequest> requests = ArgumentCaptor.forClass(EmailTemplateRequest.class);
        verify(outbox, times(2)).enqueue(keys.capture(), requests.capture());
        String prefix = "support-ticket:" + TICKET;
        assertThat(keys.getAllValues()).containsExactly(prefix + ":receipt", prefix + ":platform");
        Map<String, String> base = Map.of("ticketId", TICKET.toString(), "ticketUrl", "https://app.example.test/support-tickets/" + TICKET);
        assertThat(requests.getAllValues()).containsExactly(
                new EmailTemplateRequest(EmailTemplate.SUPPORT_TICKET_RECEIPT, "creator@example.test", Locale.forLanguageTag("vi"), base, Map.of(), null),
                new EmailTemplateRequest(EmailTemplate.SUPPORT_TICKET_PLATFORM_NOTICE, "support@example.test", Locale.forLanguageTag("vi"), base, Map.of(), null));
        assertThat(jdbc.calls).containsExactly(new QueryCall(EMAIL_SQL, List.of(TICKET)));
        verify(mailboxes).current(USER);
    }

    @Test void missingEligibleCreatorStillNotifiesPlatformButNeverSendsUpdate() {
        EmailOutboxService outbox = mock(EmailOutboxService.class);
        SupportTicketEmailPublisher service = new SupportTicketEmailPublisher(new SupportTicketRepository(jdbc, new SupportTicketPolicy(3, 5, java.time.Duration.ofHours(72), "Asia/Ho_Chi_Minh")), outbox, emailProperties("support@example.test"), mock(VerifiedMailboxes.class));
        service.created(TICKET);
        ArgumentCaptor<EmailTemplateRequest> request = ArgumentCaptor.forClass(EmailTemplateRequest.class);
        verify(outbox).enqueue(eq("support-ticket:" + TICKET + ":platform"), request.capture());
        assertThat(request.getValue().template()).isEqualTo(EmailTemplate.SUPPORT_TICKET_PLATFORM_NOTICE);
        assertThat(request.getValue().recipient()).isEqualTo("support@example.test");
        verifyNoMoreInteractions(outbox);
    }

    @Test void blankPlatformAddressAndMissingCreatorEnqueueNothing() {
        EmailOutboxService outbox = mock(EmailOutboxService.class);
        new SupportTicketEmailPublisher(new SupportTicketRepository(jdbc, new SupportTicketPolicy(3, 5, java.time.Duration.ofHours(72), "Asia/Ho_Chi_Minh")), outbox, emailProperties(" "), mock(VerifiedMailboxes.class)).created(TICKET);
        verifyNoInteractions(outbox);
        assertThat(jdbc.calls).containsExactly(new QueryCall(EMAIL_SQL, List.of(TICKET)));
    }

    @Test void farmPagePreservesQueryOrderParametersPaginationAndLiveAccess() {
        authenticate(true);
        UUID second = UUID.randomUUID();
        jdbc.rows = List.of(FARM, second);
        jdbc.total = 8L;
        TenantAccessPolicy access = mock(TenantAccessPolicy.class);
        Farm firstFarm = farm(FARM, "First");
        Farm secondFarm = farm(second, "Second");
        when(access.require(FARM, false)).thenReturn(membership(firstFarm));
        when(access.require(second, false)).thenReturn(membership(secondFarm));

        var result = new FarmListingService(new FarmListingQueryRepository(jdbc), access, origins()).list(2, 3);

        assertThat(result.items()).containsExactly(FarmDto.from(firstFarm), FarmDto.from(secondFarm));
        assertThat(result.page().page()).isEqualTo(2);
        assertThat(result.page().size()).isEqualTo(3);
        assertThat(result.page().totalElements()).isEqualTo(8);
        assertThat(result.page().totalPages()).isEqualTo(3);
        assertThat(jdbc.calls).containsExactly(new QueryCall("SELECT count(*)" + FARM_FROM, List.of(USER, 0L, 7L)),
                new QueryCall("SELECT f.id" + FARM_FROM + " ORDER BY f.created_at,f.id LIMIT ? OFFSET ?", List.of(USER, 0L, 7L, 3, 6L)));
        var ordered = inOrder(access);
        ordered.verify(access).require(FARM, false);
        ordered.verify(access).require(second, false);
    }

    @Test void farmOffsetUsesLongArithmeticEvenAtMaximumPage() {
        authenticate(true);
        var result = new FarmListingService(new FarmListingQueryRepository(jdbc), mock(TenantAccessPolicy.class), origins()).list(Integer.MAX_VALUE, 50);
        assertThat(result.items()).isEmpty();
        assertThat(jdbc.calls.get(1).parameters()).containsExactly(USER, 0L, 7L, 50, 107374182350L);
    }

    @Test void invalidPagePrecedesAuthenticationAndUnauthorizedUsersNeverQuery() {
        TenantAccessPolicy access = mock(TenantAccessPolicy.class);
        FarmListingService service = new FarmListingService(new FarmListingQueryRepository(jdbc), access, origins());
        assertError(() -> service.list(-1, 20), ErrorCode.INVALID_INPUT);
        assertError(() -> service.list(0, 51), ErrorCode.INVALID_INPUT);
        assertError(() -> service.list(0, 0), ErrorCode.INVALID_INPUT);
        assertError(() -> service.list(0, 20), ErrorCode.UNAUTHORIZED);
        authenticate(false);
        assertError(() -> service.list(0, 20), ErrorCode.UNAUTHORIZED);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("not-a-user", "unused", List.of()));
        assertError(() -> service.list(0, 20), ErrorCode.UNAUTHORIZED);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(User.builder().id(USER).build(), "unused"));
        assertError(() -> service.list(0, 20), ErrorCode.UNAUTHORIZED);
        assertThat(jdbc.calls).isEmpty();
        verifyNoInteractions(access);
    }

    @Test void farmListingDoesNotBypassAccessRevokedAfterIdQuery() {
        authenticate(true);
        jdbc.rows = List.of(FARM);
        TenantAccessPolicy access = mock(TenantAccessPolicy.class);
        when(access.require(FARM, false)).thenThrow(new AppException(ErrorCode.FORBIDDEN));
        assertError(() -> new FarmListingService(new FarmListingQueryRepository(jdbc), access, origins()).list(0, 20), ErrorCode.FORBIDDEN);
    }

    @Test void creatorWithoutMailboxProofOnlyQueuesPlatformNotice() {
        jdbc.rows = List.of(USER);
        EmailOutboxService outbox = mock(EmailOutboxService.class);
        VerifiedMailboxes mailboxes = mock(VerifiedMailboxes.class);
        when(mailboxes.current(USER)).thenReturn(Optional.empty());
        new SupportTicketEmailPublisher(new SupportTicketRepository(jdbc,
                new SupportTicketPolicy(3, 5, java.time.Duration.ofHours(72), "Asia/Ho_Chi_Minh")),
                outbox, emailProperties("support@example.test"), mailboxes).created(TICKET);
        ArgumentCaptor<EmailTemplateRequest> request = ArgumentCaptor.forClass(EmailTemplateRequest.class);
        verify(outbox).enqueue(eq("support-ticket:" + TICKET + ":platform"), request.capture());
        assertThat(request.getValue().recipient()).isEqualTo("support@example.test");
        verifyNoMoreInteractions(outbox);
    }

    private static AuthenticatedSessionOrigins origins() {
        AuthenticatedSessionOrigins origins = mock(AuthenticatedSessionOrigins.class);
        when(origins.current()).thenReturn(new AuthenticationOrigin(USER, 0, 7));
        return origins;
    }

    private static void assertError(Runnable action, ErrorCode code) {
        assertThatThrownBy(action::run).isInstanceOf(AppException.class)
                .satisfies(error -> assertThat(((AppException) error).getErrorCode()).isEqualTo(code));
    }

    private static Detail ticket() {
        return new Detail(TICKET, FARM, USER, "Title", "Content", Category.TECHNICAL, Priority.NORMAL, Status.OPEN,
                null, Instant.parse("2026-01-01T00:00:00Z"), Instant.parse("2026-01-02T00:00:00Z"), 3, null, null,
                null, null, null, null, null, null, null, null, null, 0, null, List.of());
    }

    private static EmailProperties emailProperties(String supportTo) {
        return new EmailProperties("smtp", "noreply@example.test", supportTo, "https://app.example.test", "vi", null);
    }

    private static void authenticate(boolean enabled) {
        User user = User.builder().id(USER).enabled(enabled).build();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, "unused", List.of()));
    }

    private static Farm farm(UUID id, String name) {
        Farm farm = new Farm();
        farm.setId(id);
        farm.setName(name);
        return farm;
    }

    private static FarmMembership membership(Farm farm) {
        FarmMembership membership = new FarmMembership();
        membership.setFarm(farm);
        return membership;
    }

    private record QueryCall(String sql, List<Object> parameters) { }

    private static final class RecordingJdbc extends JdbcTemplate {
        private final List<QueryCall> calls = new ArrayList<>();
        private List<?> rows = List.of();
        private Long total = 0L;

        @Override public <T> List<T> query(String sql, RowMapper<T> mapper, Object... args) {
            calls.add(new QueryCall(sql, List.of(args)));
            List<T> result = new ArrayList<>();
            try {
                for (int i = 0; i < rows.size(); i++) {
                    ResultSet row = mock(ResultSet.class);
                    Object value = rows.get(i);
                    if (value instanceof UUID id) when(row.getObject(1, UUID.class)).thenReturn(id);
                    if (value instanceof String email) when(row.getString(1)).thenReturn(email);
                    result.add(mapper.mapRow(row, i));
                }
            } catch (SQLException error) {
                throw new AssertionError(error);
            }
            return result;
        }

        @Override public <T> T queryForObject(String sql, Class<T> type, Object... args) {
            calls.add(new QueryCall(sql, List.of(args)));
            return type.cast(total);
        }
    }
}
