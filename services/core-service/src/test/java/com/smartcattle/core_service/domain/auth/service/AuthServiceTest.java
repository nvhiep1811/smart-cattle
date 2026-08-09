package com.smartcattle.core_service.domain.auth.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.dto.*;
import com.smartcattle.core_service.domain.auth.entity.RefreshToken;
import com.smartcattle.core_service.domain.auth.entity.Role;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.RefreshTokenRepository;
import com.smartcattle.core_service.domain.auth.repository.UserCredentialRepository;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private UserCredentialRepository userCredentialRepository;

    @Mock
    private RefreshTokenRepository refreshTokenRepository;

    @Mock
    private PasswordResetRedisService passwordResetRedisService;

    @Mock
    private PasswordService passwordService;

    @Mock
    private JwtService jwtService;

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
                .role(Role.ROLE_WORKER)
                .enabled(true)
                .build();
    }

    @Test
    @DisplayName("Register should assign ROLE_WORKER unconditionally for security")
    void register_Success() {
        RegisterRequest request = new RegisterRequest();
        request.setUsername("testuser");
        request.setEmail("test@smartcattle.com");
        request.setPassword("password123");

        when(userRepository.existsByUsername(anyString())).thenReturn(false);
        when(userRepository.existsByEmail(anyString())).thenReturn(false);
        when(passwordService.encode("password123")).thenReturn("encodedPassword");
        when(userRepository.save(any(User.class))).thenReturn(sampleUser);
        when(jwtService.generateToken(any(User.class))).thenReturn("jwt_access_token");
        when(jwtService.generateRefreshTokenString()).thenReturn("refresh_token_string");
        when(jwtService.getJwtRefreshExpirationMs()).thenReturn(604800000L);
        when(refreshTokenRepository.save(any(RefreshToken.class))).thenAnswer(i -> i.getArgument(0));

        AuthResponse response = authService.register(request);

        assertNotNull(response);
        assertEquals("jwt_access_token", response.getToken());
        assertEquals("refresh_token_string", response.getRefreshToken());
        assertEquals(Role.ROLE_WORKER, response.getUser().getRole());
        verify(userRepository, times(1)).save(any(User.class));
    }

    @Test
    @DisplayName("Register should throw AppException if username exists")
    void register_DuplicateUsername_ThrowsAppException() {
        RegisterRequest request = new RegisterRequest();
        request.setUsername("testuser");
        request.setEmail("test@smartcattle.com");
        request.setPassword("password123");

        when(userRepository.existsByUsername("testuser")).thenReturn(true);

        AppException exception = assertThrows(AppException.class, () -> authService.register(request));
        assertEquals(ErrorCode.USERNAME_ALREADY_EXISTS, exception.getErrorCode());
    }

    @Test
    @DisplayName("Password login should succeed for active user")
    void passwordLogin_Success() {
        PasswordLoginRequest request = new PasswordLoginRequest();
        request.setUsernameOrEmail("testuser");
        request.setPassword("password123");

        when(userRepository.findByUsernameOrEmail("testuser", "testuser")).thenReturn(Optional.of(sampleUser));
        when(passwordService.matches("password123", "encodedPassword")).thenReturn(true);
        when(jwtService.generateToken(sampleUser)).thenReturn("jwt_access_token");
        when(jwtService.generateRefreshTokenString()).thenReturn("refresh_token_string");
        when(refreshTokenRepository.save(any(RefreshToken.class))).thenAnswer(i -> i.getArgument(0));

        AuthResponse response = authService.passwordLogin(request);

        assertNotNull(response);
        assertEquals("jwt_access_token", response.getToken());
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
        assertEquals(ErrorCode.UNAUTHORIZED, exception.getErrorCode());
        assertTrue(exception.getMessage().contains("disabled"));
    }

    @Test
    @DisplayName("ForgotPassword should store token in Redis with 15m TTL")
    void forgotPassword_Success() {
        ForgotPasswordRequest request = new ForgotPasswordRequest();
        request.setEmailOrUsername("testuser");

        when(userRepository.findByUsernameOrEmail("testuser", "testuser")).thenReturn(Optional.of(sampleUser));

        ForgotPasswordResponse response = authService.forgotPassword(request);

        assertNotNull(response);
        assertNotNull(response.getResetToken());
        verify(passwordResetRedisService, times(1)).saveResetToken(anyString(), eq(userId), eq(15L));
    }

    @Test
    @DisplayName("ResetPassword should consume Redis token and update password")
    void resetPassword_Success() {
        ResetPasswordRequest request = new ResetPasswordRequest();
        request.setResetToken("valid_reset_token");
        request.setNewPassword("newPassword123");

        when(passwordResetRedisService.consumeResetToken("valid_reset_token")).thenReturn(Optional.of(userId));
        when(userRepository.findById(userId)).thenReturn(Optional.of(sampleUser));
        when(passwordService.encode("newPassword123")).thenReturn("newEncodedPassword");

        authService.resetPassword(request);

        verify(userRepository, times(1)).save(sampleUser);
        verify(refreshTokenRepository, times(1)).deleteByUser(sampleUser);
        assertEquals("newEncodedPassword", sampleUser.getPassword());
    }
}
