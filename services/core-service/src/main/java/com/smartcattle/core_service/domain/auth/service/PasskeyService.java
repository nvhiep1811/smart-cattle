package com.smartcattle.core_service.domain.auth.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.dto.*;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.entity.WebAuthnCredential;
import com.smartcattle.core_service.domain.auth.repository.WebAuthnCredentialRepository;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.yubico.webauthn.*;
import com.yubico.webauthn.data.*;
import com.yubico.webauthn.exception.AssertionFailedException;
import com.yubico.webauthn.exception.RegistrationFailedException;
import jakarta.servlet.http.HttpServletRequest;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.util.Base64;
import java.util.UUID;
import java.time.Duration;
import java.time.Instant;

@Slf4j
@Service
@RequiredArgsConstructor
public class PasskeyService {

    private static final long SESSION_TTL_MINUTES = 5;
    private static final String REDIS_REG_PREFIX = "auth:passkey:reg:";
    private static final String REDIS_ASSERT_PREFIX = "auth:passkey:assert:";

    private final RelyingParty relyingParty;
    private final UserRepository userRepository;
    private final WebAuthnCredentialRepository webAuthnCredentialRepository;
    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;
    private final AuthEmailNotices emailNotices;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class RedisRegistrationSessionData {
        private UUID userId;
        private String creationOptionsJson;
        private String host;
        private String proto;
        private Long reauthenticatedAtEpochMillis;
        private Long reauthenticationTokenVersion;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class RedisAssertionSessionData {
        private String assertionRequestJson;
        private String host;
        private String proto;
    }

    public RelyingParty getRelyingParty(String hostHeader, String protoHeader) {
        // Retain the public API, but only server configuration defines trusted origins.
        return relyingParty;
    }

    private RelyingParty extractRelyingParty(HttpServletRequest httpRequest) {
        return relyingParty;
    }

    @SneakyThrows
    public PasskeyRegisterOptionsResponse createRegistrationOptions(
            User user, HttpServletRequest httpRequest, Instant reauthenticatedAt, long reauthenticationTokenVersion) {
        if (!isRecentReauthentication(reauthenticatedAt, Instant.now())) {
            throw new AppException(ErrorCode.PASSKEY_REGISTRATION_FAILED, "Recent password reauthentication is required");
        }
        RelyingParty relyingParty = extractRelyingParty(httpRequest);

        String userHandleStr = Base64.getUrlEncoder().withoutPadding().encodeToString(user.getId().toString().getBytes());

        UserIdentity userIdentity = UserIdentity.builder()
                .name(user.getUsername())
                .displayName(user.getDisplayName() != null ? user.getDisplayName() : user.getUsername())
                .id(ByteArray.fromBase64Url(userHandleStr))
                .build();

        StartRegistrationOptions options = StartRegistrationOptions.builder()
                .user(userIdentity)
                .build();

        PublicKeyCredentialCreationOptions creationOptions = relyingParty.startRegistration(options);
        String registrationId = UUID.randomUUID().toString();

        try {
            String clientOptionsJson = creationOptions.toCredentialsCreateJson();
            String serverOptionsJson = creationOptions.toJson();
            // Keep legacy session fields readable during rolling deployments, but never trust them.
            RedisRegistrationSessionData data = new RedisRegistrationSessionData(user.getId(), serverOptionsJson,
                    null, null, reauthenticatedAt.toEpochMilli(), reauthenticationTokenVersion);
            String jsonPayload = objectMapper.writeValueAsString(data);

            // Store in Redis with 5-minute TTL
            stringRedisTemplate.opsForValue().set(REDIS_REG_PREFIX + registrationId, jsonPayload, Duration.ofMinutes(SESSION_TTL_MINUTES));

            return PasskeyRegisterOptionsResponse.builder()
                    .registrationId(registrationId)
                    .optionsJson(clientOptionsJson)
                    .build();
        } catch (JsonProcessingException e) {
            throw new AppException(ErrorCode.PASSKEY_REGISTRATION_FAILED, "Failed to serialize WebAuthn registration options to JSON");
        }
    }

    @Transactional
    public WebAuthnCredential verifyRegistration(PasskeyRegisterVerifyRequest request, HttpServletRequest httpRequest) throws RegistrationFailedException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof User currentUser) || currentUser.getId() == null) {
            throw new AppException(ErrorCode.UNAUTHORIZED);
        }

        String redisKey = REDIS_REG_PREFIX + request.getRegistrationId();
        // Consume before verification so failed attempts cannot replay the same challenge.
        String jsonPayload = stringRedisTemplate.opsForValue().getAndDelete(redisKey);
        if (jsonPayload == null) {
            throw new AppException(ErrorCode.PASSKEY_REGISTRATION_FAILED, "Invalid or expired registration session");
        }
        RedisRegistrationSessionData sessionData = objectMapper.readValue(jsonPayload, RedisRegistrationSessionData.class);
        if (!currentUser.getId().equals(sessionData.getUserId())) {
            throw new AppException(ErrorCode.PASSKEY_REGISTRATION_FAILED, "Registration session does not belong to the authenticated user");
        }
        Long reauthenticatedAtEpochMillis = sessionData.getReauthenticatedAtEpochMillis();
        if (reauthenticatedAtEpochMillis == null
                || !isRecentReauthentication(Instant.ofEpochMilli(reauthenticatedAtEpochMillis), Instant.now())) {
            throw new AppException(ErrorCode.PASSKEY_REGISTRATION_FAILED, "Recent password reauthentication is required");
        }
        User user = userRepository.findByIdForUpdate(sessionData.getUserId())
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
        if (sessionData.getReauthenticationTokenVersion() == null
                || user.getTokenVersion() != sessionData.getReauthenticationTokenVersion()) {
            throw new AppException(ErrorCode.PASSKEY_REGISTRATION_FAILED, "Account credentials changed; reauthenticate before registering a passkey");
        }

        PublicKeyCredentialCreationOptions creationOptions = PublicKeyCredentialCreationOptions.fromJson(sessionData.getCreationOptionsJson());

        RelyingParty relyingParty = extractRelyingParty(httpRequest);

        PublicKeyCredential<AuthenticatorAttestationResponse, ClientRegistrationExtensionOutputs> pkc;
        if (request.getCredentialJson() == null || request.getCredentialJson().isBlank()) {
            throw new AppException(ErrorCode.PASSKEY_REGISTRATION_FAILED, "Invalid passkey registration response");
        }
        // Only client response parsing is a client error; stored-session IO remains a server error.
        try {
            pkc = PublicKeyCredential.parseRegistrationResponseJson(request.getCredentialJson());
        } catch (IOException | IllegalArgumentException e) {
            throw new AppException(ErrorCode.PASSKEY_REGISTRATION_FAILED, "Invalid passkey registration response");
        }
        if (pkc == null) {
            throw new AppException(ErrorCode.PASSKEY_REGISTRATION_FAILED, "Invalid passkey registration response");
        }

        RegistrationResult result = relyingParty.finishRegistration(FinishRegistrationOptions.builder()
                .request(creationOptions)
                .response(pkc)
                .build());

        String userHandleStr = Base64.getUrlEncoder().withoutPadding().encodeToString(user.getId().toString().getBytes());

        String deviceId = request.getDeviceId() != null && !request.getDeviceId().isBlank()
                ? request.getDeviceId().trim()
                : httpRequest.getHeader("X-Device-Id");

        // A client-provided device ID is metadata, never authority to revoke credentials.
        WebAuthnCredential credential = WebAuthnCredential.builder()
                .user(user)
                .credentialId(result.getKeyId().getId().getBase64Url())
                .publicKey(result.getPublicKeyCose().getBase64Url())
                .signatureCount(result.getSignatureCount())
                .userHandle(userHandleStr)
                .credentialName(request.getCredentialName() != null && !request.getCredentialName().isBlank() ? request.getCredentialName() : "Passkey Device")
                .deviceId(deviceId != null && !deviceId.isBlank() ? deviceId.trim() : null)
                .build();

        WebAuthnCredential saved = webAuthnCredentialRepository.save(credential);
        emailNotices.securityEvent(user, "PASSKEY_ADDED");
        return saved;
    }

    public PasskeyLoginOptionsResponse createLoginOptions(PasskeyLoginOptionsRequest request, HttpServletRequest httpRequest) {
        RelyingParty relyingParty = extractRelyingParty(httpRequest);

        // Never enumerate credentials from an unauthenticated hint. Bind it only to the
        // server-side challenge so finishAssertion still verifies the requested identity.
        AssertionRequest assertionRequest = relyingParty.startAssertion(StartAssertionOptions.builder().build());
        String assertionId = UUID.randomUUID().toString();

        try {
            String clientOptionsJson = assertionRequest.toCredentialsGetJson();
            if (request != null && request.getUsernameOrEmail() != null && !request.getUsernameOrEmail().isBlank()) {
                assertionRequest = assertionRequest.toBuilder().username(request.getUsernameOrEmail().trim()).build();
            }
            String serverAssertionJson = assertionRequest.toJson();
            RedisAssertionSessionData data = new RedisAssertionSessionData(serverAssertionJson, null, null);
            String jsonPayload = objectMapper.writeValueAsString(data);

            // Store in Redis with 5-minute TTL
            stringRedisTemplate.opsForValue().set(REDIS_ASSERT_PREFIX + assertionId, jsonPayload, Duration.ofMinutes(SESSION_TTL_MINUTES));

            return PasskeyLoginOptionsResponse.builder()
                    .assertionId(assertionId)
                    .optionsJson(clientOptionsJson)
                    .build();
        } catch (JsonProcessingException e) {
            throw new AppException(ErrorCode.PASSKEY_LOGIN_FAILED, "Failed to serialize WebAuthn assertion options to JSON");
        }
    }

    @Transactional
    public User verifyLogin(PasskeyLoginVerifyRequest request, HttpServletRequest httpRequest) throws AssertionFailedException, IOException {
        String redisKey = REDIS_ASSERT_PREFIX + request.getAssertionId();
        String jsonPayload = stringRedisTemplate.opsForValue().getAndDelete(redisKey);
        if (jsonPayload == null) {
            throw new AppException(ErrorCode.PASSKEY_LOGIN_FAILED, "Invalid or expired assertion session");
        }
        RedisAssertionSessionData sessionData = objectMapper.readValue(jsonPayload, RedisAssertionSessionData.class);
        AssertionRequest assertionRequest = AssertionRequest.fromJson(sessionData.getAssertionRequestJson());

        RelyingParty relyingParty = extractRelyingParty(httpRequest);

        PublicKeyCredential<AuthenticatorAssertionResponse, ClientAssertionExtensionOutputs> pkc;
        if (request.getCredentialJson() == null || request.getCredentialJson().isBlank()) {
            throw new AppException(ErrorCode.PASSKEY_LOGIN_FAILED, "Invalid passkey login response");
        }
        // Do not turn corrupt stored sessions or verifier failures into client parsing errors.
        try {
            pkc = PublicKeyCredential.parseAssertionResponseJson(request.getCredentialJson());
        } catch (IOException | IllegalArgumentException e) {
            throw new AppException(ErrorCode.PASSKEY_LOGIN_FAILED, "Invalid passkey login response");
        }
        if (pkc == null) {
            throw new AppException(ErrorCode.PASSKEY_LOGIN_FAILED, "Invalid passkey login response");
        }

        AssertionResult result = relyingParty.finishAssertion(FinishAssertionOptions.builder()
                .request(assertionRequest)
                .response(pkc)
                .build());

        if (!result.isSuccess()) {
            throw new AppException(ErrorCode.PASSKEY_LOGIN_FAILED, "Passkey verification failed");
        }

        String credId = result.getCredential().getCredentialId().getBase64Url();
        webAuthnCredentialRepository.findByCredentialId(credId).ifPresent(c -> {
            c.setSignatureCount(result.getSignatureCount());
            webAuthnCredentialRepository.save(c);
        });

        String username = result.getUsername();
        User user = userRepository.findByUsernameOrEmail(username, username)
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));

        if (!user.isEnabled()) {
            throw new AppException(ErrorCode.UNAUTHORIZED, "Account has been disabled. Please contact administrator.");
        }

        return user;
    }

    private boolean isRecentReauthentication(Instant authenticatedAt, Instant now) {
        return authenticatedAt != null && !authenticatedAt.isAfter(now)
                && !authenticatedAt.isBefore(now.minus(Duration.ofMinutes(SESSION_TTL_MINUTES)));
    }
}
