package com.smartcattle.core_service.domain.auth.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.dto.*;
import com.smartcattle.core_service.domain.auth.entity.RefreshToken;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.RefreshTokenRepository;
import com.smartcattle.core_service.domain.auth.repository.WebAuthnCredentialRepository;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.repository.MailboxProofRepository;
import com.smartcattle.core_service.domain.auth.api.AccountMemberships;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import com.smartcattle.core_service.domain.auth.service.PasswordResetRedisService.ResetToken;

import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private WebAuthnCredentialRepository webAuthnCredentialRepository;

    @Mock
    private RefreshTokenRepository refreshTokenRepository;

    @Mock
    private PasswordResetRedisService passwordResetRedisService;

    @Mock
    private PasswordService passwordService;

    @Mock
    private JwtService jwtService;

    @Mock
    private AccountMemberships memberships;

    @Mock
    private PasswordResetDelivery resetDelivery;

    @Mock
    private PasswordLoginThrottle passwordLoginThrottle;

    @Mock
    private AuthEmailNotices emailNotices;

    @Mock
    private EntityManager entities;

    @Mock
    private MailboxProofRepository mailboxProofs;

    @Spy
    private SessionDeviceReader sessionDevices = new SessionDeviceReader(null);

    @InjectMocks
    private AuthService authService;

    private User sampleUser;
    private UUID userId;

    @BeforeEach
    void setUp() {
        userId = UUID.randomUUID();
        sampleUser = User.builder()
                .id(userId)
                .username("testuser")
                .email("test@smartcattle.com")
                .password("encodedPassword")
                .displayName("Test User")
                .enabled(true)
                .build();
    }

    @Test
    @DisplayName("Auth service must not expose standalone account registration")
    void standaloneRegistrationIsRemovedFromAuthService() {
        assertFalse(Arrays.stream(AuthService.class.getDeclaredMethods())
                .anyMatch(method -> method.getName().equals("register")));
    }

    @Test
    @DisplayName("Password login should succeed for active user")
    void passwordLogin_Success() {
        PasswordLoginRequest request = new PasswordLoginRequest();
        request.setUsernameOrEmail("testuser");
        request.setPassword("password123");

        when(userRepository.findByUsernameOrEmail("testuser", "testuser")).thenReturn(Optional.of(sampleUser));
        when(userRepository.findById(userId)).thenReturn(Optional.of(sampleUser));
        when(passwordService.matches("password123", "encodedPassword")).thenReturn(true);
        when(jwtService.generateToken(sampleUser, 1)).thenReturn("jwt_access_token");
        when(jwtService.generateRefreshTokenString()).thenReturn("refresh_token_string");
        when(refreshTokenRepository.save(any(RefreshToken.class))).thenAnswer(i -> i.getArgument(0));

        AuthResponse response = authService.passwordLogin(request);

        assertNotNull(response);
        assertEquals("jwt_access_token", response.getToken());
        assertEquals(1, sampleUser.getAuthenticationGeneration());
        var issuedRefresh = ArgumentCaptor.forClass(RefreshToken.class);
        verify(refreshTokenRepository).save(issuedRefresh.capture());
        assertEquals(1, issuedRefresh.getValue().getAuthenticationGeneration());
        verify(passwordLoginThrottle).loginBudget("testuser", sampleUser);
    }

    @Test
    @DisplayName("Password login should fail if user account is disabled")
    void passwordLogin_DisabledUser_ThrowsAppException() {
        sampleUser.setEnabled(false);
        PasswordLoginRequest request = new PasswordLoginRequest();
        request.setUsernameOrEmail("testuser");
        request.setPassword("password123");

        when(userRepository.findByUsernameOrEmail("testuser", "testuser")).thenReturn(Optional.of(sampleUser));

        AppException exception = assertThrows(AppException.class, () -> authService.passwordLogin(request));
        assertEquals(ErrorCode.INVALID_CREDENTIALS, exception.getErrorCode());
        verify(passwordLoginThrottle).loginBudget("testuser", sampleUser);
    }

    @Test
    void browserPasswordAuthenticationReturnsOnlyIdentityAndDoesNotCreateTokens() {
        PasswordLoginRequest request = new PasswordLoginRequest();
        request.setUsernameOrEmail("testuser"); request.setPassword("password123");
        sampleUser.setTokenVersion(7);
        when(userRepository.findByUsernameOrEmail("testuser", "testuser")).thenReturn(Optional.of(sampleUser));
        when(userRepository.findById(userId)).thenReturn(Optional.of(sampleUser));
        when(passwordService.matches("password123", "encodedPassword")).thenReturn(true);
        var identity = authService.authenticatePassword(request);
        assertEquals(userId, identity.userId()); assertEquals(7, identity.tokenVersion());
        verify(passwordLoginThrottle).loginBudget("testuser", sampleUser);
        verifyNoInteractions(jwtService, refreshTokenRepository);
    }

    @Test
    void browserPasswordAuthenticationRechecksCredentialAfterTheAccountLock() {
        PasswordLoginRequest request = new PasswordLoginRequest();
        request.setUsernameOrEmail("testuser"); request.setPassword("password123");
        when(userRepository.findByUsernameOrEmail("testuser", "testuser")).thenReturn(Optional.of(sampleUser));
        when(userRepository.findById(userId)).thenReturn(Optional.of(sampleUser));
        when(passwordService.matches("password123", "encodedPassword")).thenReturn(true);
        doAnswer(call -> { sampleUser.setPassword("changedWhileWaiting"); return null; })
                .when(entities).refresh(sampleUser, LockModeType.PESSIMISTIC_WRITE);
        assertThrows(AppException.class, () -> authService.authenticatePassword(request));
        verifyNoInteractions(jwtService, refreshTokenRepository);
    }

    @Test
    @DisplayName("ForgotPassword should store token in Redis with 15m TTL")
    void forgotPassword_Success() {
        ForgotPasswordRequest request = new ForgotPasswordRequest();
        request.setEmailOrUsername("testuser");

        when(resetDelivery.available()).thenReturn(true);
        when(userRepository.findByUsernameOrEmail("testuser", "testuser")).thenReturn(Optional.of(sampleUser));
        when(userRepository.findById(userId)).thenReturn(Optional.of(sampleUser));
        when(resetDelivery.send(eq("test@smartcattle.com"), anyString(), any(Instant.class)))
                .thenReturn(CompletableFuture.completedFuture(null));

        ForgotPasswordResponse response = authService.forgotPassword(request);

        assertNotNull(response);
        assertNotNull(response.getMessage());
        verify(passwordResetRedisService, times(1)).saveResetToken(anyString(), eq(userId), eq("encodedPassword"), eq(15L));
        verify(resetDelivery, times(1)).send(eq("test@smartcattle.com"), anyString(), any(Instant.class));
    }

    @Test
    void forgotPasswordForSuperAdminSendsTheAdminConsoleLink() {
        ForgotPasswordRequest request = new ForgotPasswordRequest();
        request.setEmailOrUsername("testuser");
        sampleUser.setPlatformRole(com.smartcattle.core_service.domain.auth.entity.PlatformRole.SUPER_ADMIN);

        when(resetDelivery.available()).thenReturn(true);
        when(userRepository.findByUsernameOrEmail("testuser", "testuser")).thenReturn(Optional.of(sampleUser));
        when(userRepository.findById(userId)).thenReturn(Optional.of(sampleUser));
        when(resetDelivery.sendToPlatformAdministrator(eq("test@smartcattle.com"), anyString(), any(Instant.class)))
                .thenReturn(CompletableFuture.completedFuture(null));

        authService.forgotPassword(request);

        verify(resetDelivery, times(1))
                .sendToPlatformAdministrator(eq("test@smartcattle.com"), anyString(), any(Instant.class));
        verify(resetDelivery, never()).send(anyString(), anyString(), any(Instant.class));
    }

    @Test
    void forgotPasswordPassesCreationDeadlineToDeliveryWithoutExtendingTheTtl() {
        AtomicReference<Instant> deadline = new AtomicReference<>();
        PasswordResetDelivery capturing = new PasswordResetDelivery() {
            public boolean available() { return true; }
            @Override
            public CompletableFuture<Void> send(String email, String token, Instant expiresAt) {
                deadline.set(expiresAt);
                return CompletableFuture.completedFuture(null);
            }
        };
        ReflectionTestUtils.setField(authService, "resetDelivery", capturing);
        when(userRepository.findByUsernameOrEmail("testuser", "testuser")).thenReturn(Optional.of(sampleUser));
        when(userRepository.findById(userId)).thenReturn(Optional.of(sampleUser));
        ForgotPasswordRequest request = new ForgotPasswordRequest();
        request.setEmailOrUsername("testuser");
        Instant before = Instant.now();
        authService.forgotPassword(request);
        Instant after = Instant.now();
        assertNotNull(deadline.get());
        assertFalse(deadline.get().isBefore(before.plusSeconds(900)));
        assertFalse(deadline.get().isAfter(after.plusSeconds(900)));
        verify(passwordResetRedisService).saveResetToken(anyString(), eq(userId), eq("encodedPassword"), eq(15L));
    }

    @Test
    @DisplayName("ForgotPassword should invalidate the token when asynchronous delivery fails")
    void forgotPassword_DeliveryFutureFails_InvalidatesToken() {
        ForgotPasswordRequest request = new ForgotPasswordRequest();
        request.setEmailOrUsername("testuser");

        when(resetDelivery.available()).thenReturn(true);
        when(userRepository.findByUsernameOrEmail("testuser", "testuser")).thenReturn(Optional.of(sampleUser));
        when(userRepository.findById(userId)).thenReturn(Optional.of(sampleUser));
        when(resetDelivery.send(eq("test@smartcattle.com"), anyString(), any(Instant.class)))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("smtp unavailable")));

        authService.forgotPassword(request);

        var token = ArgumentCaptor.forClass(String.class);
        verify(passwordResetRedisService).saveResetToken(token.capture(), eq(userId), eq("encodedPassword"), eq(15L));
        verify(passwordResetRedisService).consumeResetToken(token.getValue());
    }

    @Test
    @DisplayName("ResetPassword should consume Redis token and update password")
    void resetPassword_Success() {
        ResetPasswordRequest request = new ResetPasswordRequest();
        request.setResetToken("valid_reset_token");
        request.setNewPassword("newPassword123");

        when(passwordResetRedisService.getUserIdByResetToken("valid_reset_token")).thenReturn(Optional.of(userId));
        when(passwordResetRedisService.consumeResetToken("valid_reset_token"))
                .thenReturn(Optional.of(ResetToken.forCredential(userId, sampleUser.getPassword())));
        when(userRepository.findById(userId)).thenReturn(Optional.of(sampleUser));
        when(passwordService.encode("newPassword123")).thenReturn("newEncodedPassword");

        authService.resetPassword(request);

        verify(userRepository, times(1)).save(sampleUser);
        verify(refreshTokenRepository, times(1)).deleteByUser(sampleUser);
        verify(passwordLoginThrottle).clearForAccount(userId);
        verify(emailNotices).passwordReset(sampleUser);
        assertEquals("newEncodedPassword", sampleUser.getPassword());
    }

    @Test
    void unverifiedAccountCannotUsePasswordLogin() {
        sampleUser.setEmailVerified(false);
        PasswordLoginRequest request = new PasswordLoginRequest();
        request.setUsernameOrEmail("testuser");
        request.setPassword("password123");
        when(userRepository.findByUsernameOrEmail("testuser", "testuser"))
                .thenReturn(Optional.of(sampleUser));

        assertThrows(AppException.class, () -> authService.passwordLogin(request));
        verifyNoInteractions(jwtService);
    }

    @Test
    void loginRecordsTheDeviceAndWhenTheSessionStarted() {
        PasswordLoginRequest request = new PasswordLoginRequest();
        request.setUsernameOrEmail("testuser");
        request.setPassword("password123");
        when(userRepository.findByUsernameOrEmail("testuser", "testuser")).thenReturn(Optional.of(sampleUser));
        when(userRepository.findById(userId)).thenReturn(Optional.of(sampleUser));
        when(passwordService.matches("password123", "encodedPassword")).thenReturn(true);
        when(jwtService.generateRefreshTokenString()).thenReturn("refresh_token_string");
        doReturn(new SessionDevice("Mozilla/5.0 (Macintosh)", "203.113.45.x")).when(sessionDevices).current();
        Instant before = Instant.now();

        authService.passwordLogin(request);

        var issued = ArgumentCaptor.forClass(RefreshToken.class);
        verify(refreshTokenRepository).save(issued.capture());
        assertEquals("Mozilla/5.0 (Macintosh)", issued.getValue().getUserAgent());
        assertEquals("203.113.45.x", issued.getValue().getIpPrefix());
        assertFalse(issued.getValue().getSignedInAt().isBefore(before));
    }

    @Test
    void refreshKeepsWhenTheSessionStartedAndRecordsWhereItIsUsedNow() {
        Instant signedIn = Instant.parse("2026-12-01T07:00:00Z");
        UUID family = UUID.randomUUID();
        RefreshToken old = RefreshToken.builder().user(sampleUser).token("old").familyId(family)
                .authenticationGeneration(4).tokenVersion(sampleUser.getTokenVersion())
                .expiryDate(Instant.now().plusSeconds(3600)).signedInAt(signedIn)
                .userAgent("Old browser").ipPrefix("10.0.0.x").build();
        when(refreshTokenRepository.findUserIdByToken(anyString())).thenReturn(Optional.of(userId));
        when(userRepository.findById(userId)).thenReturn(Optional.of(sampleUser));
        when(refreshTokenRepository.findByToken(anyString())).thenReturn(Optional.of(old));
        when(jwtService.generateRefreshTokenString()).thenReturn("next_refresh");
        doReturn(new SessionDevice("Mozilla/5.0 (iPhone)", "203.113.45.x")).when(sessionDevices).current();

        authService.refreshSession("current_refresh");

        var saved = ArgumentCaptor.forClass(RefreshToken.class);
        verify(refreshTokenRepository, times(2)).save(saved.capture());
        RefreshToken next = saved.getAllValues().get(1);
        assertEquals(family, next.getFamilyId());
        assertEquals(signedIn, next.getSignedInAt());
        assertEquals("Mozilla/5.0 (iPhone)", next.getUserAgent());
        assertEquals("203.113.45.x", next.getIpPrefix());
    }
}
