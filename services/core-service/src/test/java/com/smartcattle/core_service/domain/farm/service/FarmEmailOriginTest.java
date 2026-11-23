package com.smartcattle.core_service.domain.farm.service;

import com.smartcattle.core_service.domain.farm.dto.FarmWorkerDtos.Activation;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.api.AuthRegistrationAccounts;
import com.smartcattle.core_service.domain.auth.api.RegistrationEmailThrottle;
import com.smartcattle.core_service.domain.auth.api.AuthWorkerAccounts;
import com.smartcattle.core_service.domain.auth.api.VerifiedAccountSessions;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.farm.dto.OnboardingRequest;
import com.smartcattle.core_service.domain.farm.entity.Farm;
import com.smartcattle.core_service.domain.farm.entity.FarmMembership;
import com.smartcattle.core_service.domain.farm.repository.FarmMembershipRepository;
import com.smartcattle.core_service.domain.farm.repository.FarmRegistrationDraftRepository;
import com.smartcattle.core_service.domain.farm.repository.FarmRegistrationDraftRepository.Draft;
import com.smartcattle.core_service.domain.farm.repository.FarmRepository;
import com.smartcattle.core_service.domain.farm.repository.FarmWorkerAuditRepository;
import com.smartcattle.core_service.domain.farm.repository.FarmWorkerInvitationRepository;
import com.smartcattle.core_service.domain.farm.spi.FarmSubscriptionEnrollment;
import com.smartcattle.core_service.domain.farm.spi.FarmFreeEligibility;
import com.smartcattle.core_service.domain.farm.spi.WorkerCapacity;
import com.smartcattle.core_service.domain.farm.spi.FarmSubscriptionAccess;
import com.smartcattle.core_service.domain.geo.policy.CountryCodePolicy;
import com.smartcattle.core_service.domain.geo.service.ProvinceService;
import com.smartcattle.core_service.integration.email.EmailOutboxService;
import com.smartcattle.core_service.integration.email.EmailProperties;
import com.smartcattle.core_service.integration.email.EmailTemplateRequest;
import java.time.Instant;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FarmEmailOriginTest {
    private final EmailOutboxService outbox = mock(EmailOutboxService.class);
    private final FarmRegistrationDraftRepository drafts = mock(FarmRegistrationDraftRepository.class);
    private final AuthRegistrationAccounts accounts = mock(AuthRegistrationAccounts.class);
    private final CountryCodePolicy countries = mock(CountryCodePolicy.class);
    private final FarmWorkerInvitationRepository invitations = mock(FarmWorkerInvitationRepository.class);

    @ParameterizedTest
    @CsvSource({"https://app.example.test,https://app.example.test",
            "https://app.example.test/,https://app.example.test",
            "https://app.example.test:8443/,https://app.example.test:8443",
            "http://localhost:3000/,http://localhost:3000"})
    void registrationQueuesSingleSlashVerificationLink(String configured, String expected) {
        when(countries.requireKnown("VN")).thenReturn("VN");
        verification(configured).register(new OnboardingRequest("origin_owner", "owner@example.test",
                "StrongPassword123!", "Owner", "Farm", null));
        assertActionUrl(expected + "/verify-email#token=");
    }

    @ParameterizedTest
    @CsvSource({"https://app.example.test,https://app.example.test",
            "https://app.example.test/,https://app.example.test",
            "https://app.example.test:8443/,https://app.example.test:8443",
            "http://localhost:3000/,http://localhost:3000"})
    void resendQueuesSingleSlashVerificationLink(String configured, String expected) {
        when(drafts.lockByEmail("owner@example.test")).thenReturn(pendingDraft());
        verification(configured).resend("owner@example.test");
        assertActionUrl(expected + "/verify-email#token=");
    }

    @ParameterizedTest
    @CsvSource({"https://app.example.test,https://app.example.test",
            "https://app.example.test/,https://app.example.test",
            "https://app.example.test:8443/,https://app.example.test:8443",
            "http://localhost:3000/,http://localhost:3000"})
    void invitationQueuesSingleSlashAcceptanceLink(String configured, String expected) {
        invitation(configured).issue(membership(), Activation.EMAIL);
        assertActionUrl(expected + "/worker-invitation#token=");
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://app.example.test/path", "https://app.example.test//",
            "https://app.example.test?redirect=evil", "https://app.example.test#fragment",
            "https://user@app.example.test", "https://app.example.test?", "https://app.example.test#",
            "https://app.example.test:bad", "http://app.example.test", "https:///", ""})
    void unsafeOriginsCannotQueueRegistrationResendOrInvitation(String origin) {
        when(countries.requireKnown("VN")).thenReturn("VN");
        when(drafts.lockByEmail("owner@example.test")).thenReturn(pendingDraft());

        assertUnavailable(() -> verification(origin).register(new OnboardingRequest("origin_owner",
                "owner@example.test", "StrongPassword123!", "Owner", "Farm", null)));
        assertUnavailable(() -> verification(origin).resend("owner@example.test"));
        assertUnavailable(() -> invitation(origin).issue(membership(), Activation.EMAIL));
        verify(outbox, never()).enqueue(anyString(), any(EmailTemplateRequest.class));
        verifyNoInteractions(invitations);
    }

    private FarmEmailVerificationService verification(String origin) {
        when(drafts.insert(any(Draft.class))).thenReturn(true);
        return new FarmEmailVerificationService(drafts, accounts, mock(FarmRepository.class),
                mock(FarmMembershipRepository.class), mock(FarmSubscriptionEnrollment.class), mock(FarmFreeEligibility.class), countries,
                mock(ProvinceService.class), mock(VerifiedAccountSessions.class), outbox, properties(origin),
                mock(RegistrationEmailThrottle.class));
    }

    private FarmWorkerInvitationService invitation(String origin) {
        return new FarmWorkerInvitationService(invitations, mock(FarmMembershipRepository.class),
                mock(AuthWorkerAccounts.class), mock(FarmCommandGuard.class), outbox, properties(origin),
                mock(FarmWorkerAuditRepository.class), mock(WorkerCapacity.class), mock(FarmSubscriptionAccess.class));
    }

    private static EmailProperties properties(String origin) {
        return new EmailProperties("smtp", "sender@example.test", "support@example.test", origin, "vi", null);
    }

    private static Draft pendingDraft() {
        Instant now = Instant.now();
        return new Draft(UUID.randomUUID(), "origin_owner", "owner@example.test", "fixture-hash", "Owner",
                "Farm", null, "VN", null, "fixture-token-hash", now.plusSeconds(3600),
                now.plusSeconds(86400), "fixture-old-email", now, null);
    }

    private static FarmMembership membership() {
        Farm farm = new Farm();
        farm.setId(UUID.randomUUID());
        farm.setName("Farm");
        User user = new User();
        user.setId(UUID.randomUUID());
        user.setEmail("worker@example.test");
        FarmMembership membership = new FarmMembership();
        membership.setId(UUID.randomUUID());
        membership.setFarm(farm);
        membership.setUser(user);
        return membership;
    }

    private void assertActionUrl(String prefix) {
        ArgumentCaptor<EmailTemplateRequest> request = ArgumentCaptor.forClass(EmailTemplateRequest.class);
        verify(outbox).enqueue(anyString(), request.capture());
        assertThat(request.getValue().secretVariables().get("actionUrl"))
                .startsWith(prefix).matches(Pattern.quote(prefix) + "[A-Za-z0-9_-]{43}");
    }

    private static void assertUnavailable(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(AppException.class,
                error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
    }

}
