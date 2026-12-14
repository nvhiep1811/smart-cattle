package com.smartcattle.core_service.domain.auth.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.api.AuthenticatedSessionOrigins;
import com.smartcattle.core_service.domain.auth.api.AuthenticationOrigin;
import com.smartcattle.core_service.domain.auth.dto.AccountSessionDto;
import com.smartcattle.core_service.domain.auth.entity.RefreshToken;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.RefreshTokenRepository;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AccountSessionServiceTest {
    @Mock RefreshTokenRepository tokens;
    @Mock UserRepository users;
    @Mock AuthenticatedSessionOrigins origins;
    @InjectMocks AccountSessionService sessions;

    private User me;
    private final Instant signedIn = Instant.parse("2026-12-10T08:00:00Z");
    private final Instant lastUsed = Instant.parse("2026-12-14T09:30:00Z");

    @BeforeEach void setUp() {
        me = User.builder().id(UUID.randomUUID()).tokenVersion(3).enabled(true).build();
    }

    private RefreshToken active(long generation, Instant signedInAt) {
        return RefreshToken.builder().user(me).familyId(UUID.randomUUID()).authenticationGeneration(generation)
                .tokenVersion(3).token("digest-" + generation).expiryDate(Instant.now().plusSeconds(3600))
                .createdAt(lastUsed).signedInAt(signedInAt).userAgent("Mozilla/5.0 (Macintosh)")
                .ipPrefix("203.113.45.x").build();
    }

    @Test void listsOwnActiveSessionsAndMarksTheOneMakingTheRequest() {
        RefreshToken here = active(7, signedIn);
        RefreshToken other = active(5, null);
        when(origins.current()).thenReturn(new AuthenticationOrigin(me.getId(), 3, 7));
        when(tokens.findTop50ByUser_IdAndRevokedFalseAndExpiryDateAfterOrderByCreatedAtDesc(eq(me.getId()), any()))
                .thenReturn(List.of(here, other));

        List<AccountSessionDto> list = sessions.list(me);

        assertThat(list).extracting(AccountSessionDto::id).containsExactly(here.getFamilyId(), other.getFamilyId());
        assertThat(list).extracting(AccountSessionDto::current).containsExactly(true, false);
        assertThat(list.get(0).signedInAt()).isEqualTo(signedIn);
        assertThat(list.get(0).lastUsedAt()).isEqualTo(lastUsed);
        assertThat(list.get(0).ipPrefix()).isEqualTo("203.113.45.x");
        // Rows made before sign-in time was recorded fall back to when the row was issued.
        assertThat(list.get(1).signedInAt()).isEqualTo(lastUsed);
    }

    @Test void revokingASessionThatIsNotMineIsNotFoundAndRevokesNothing() {
        UUID someoneElses = UUID.randomUUID();
        when(users.findByIdForUpdate(me.getId())).thenReturn(Optional.of(me));
        when(tokens.existsByUser_IdAndFamilyIdAndRevokedFalseAndExpiryDateAfter(eq(me.getId()), eq(someoneElses), any()))
                .thenReturn(false);

        assertThatThrownBy(() -> sessions.revoke(me, someoneElses))
                .isInstanceOfSatisfying(AppException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SESSION_NOT_FOUND));
        verify(tokens, never()).revokeActiveFamily(any());
    }

    @Test void revokingMyOtherSessionRevokesThatFamilyUnderTheUserLock() {
        UUID family = UUID.randomUUID();
        when(users.findByIdForUpdate(me.getId())).thenReturn(Optional.of(me));
        when(tokens.existsByUser_IdAndFamilyIdAndRevokedFalseAndExpiryDateAfter(eq(me.getId()), eq(family), any()))
                .thenReturn(true);

        sessions.revoke(me, family);

        InOrder order = inOrder(users, tokens);
        order.verify(users).findByIdForUpdate(me.getId());
        order.verify(tokens).revokeActiveFamily(family);
    }

    @Test void revokingOthersKeepsTheCurrentSession() {
        RefreshToken here = active(7, signedIn);
        RefreshToken laptop = active(5, signedIn);
        RefreshToken phone = active(6, signedIn);
        when(origins.current()).thenReturn(new AuthenticationOrigin(me.getId(), 3, 7));
        when(users.findByIdForUpdate(me.getId())).thenReturn(Optional.of(me));
        when(tokens.findTop50ByUser_IdAndRevokedFalseAndExpiryDateAfterOrderByCreatedAtDesc(eq(me.getId()), any()))
                .thenReturn(List.of(here, laptop, phone));

        int revoked = sessions.revokeOthers(me);

        assertThat(revoked).isEqualTo(2);
        verify(tokens).revokeActiveFamily(laptop.getFamilyId());
        verify(tokens).revokeActiveFamily(phone.getFamilyId());
        verify(tokens, never()).revokeActiveFamily(here.getFamilyId());
    }
}
