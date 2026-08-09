package com.smartcattle.core_service.domain.auth.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.dto.*;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.entity.UserCredential;
import com.smartcattle.core_service.domain.auth.repository.UserCredentialRepository;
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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.util.Base64;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Slf4j
@Service
@RequiredArgsConstructor
public class PasskeyService {

    private static final long SESSION_TTL_MINUTES = 5;
    private static final String REDIS_REG_PREFIX = "auth:passkey:reg:";
    private static final String REDIS_ASSERT_PREFIX = "auth:passkey:assert:";

    private final WebAuthnCredentialRepositoryImpl credentialRepository;
    private final UserRepository userRepository;
    private final UserCredentialRepository userCredentialRepository;
    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class RedisRegistrationSessionData {
        private UUID userId;
        private String creationOptionsJson;
        private String host;
        private String proto;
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
        String host = hostHeader;
        if (host == null || host.isBlank()) {
            host = "localhost";
        }

        String rpId = host.contains(":") ? host.substring(0, host.indexOf(":")) : host;

        String proto = protoHeader;
        if (proto == null || proto.isBlank()) {
            proto = "http";
        }

        String origin = proto + "://" + host;

        RelyingPartyIdentity identity = RelyingPartyIdentity.builder()
                .id(rpId)
                .name("SmartCattle")
                .build();

        Set<String> origins = Stream.of(
                origin,
                "https://" + rpId,
                "http://" + rpId,
                "http://localhost:5173",
                "http://localhost:8080",
                "http://127.0.0.1:5173"
        ).filter(Objects::nonNull).collect(Collectors.toSet());

        return RelyingParty.builder()
                .identity(identity)
                .credentialRepository(credentialRepository)
                .origins(origins)
                .build();
    }

    private RelyingParty extractRelyingParty(HttpServletRequest httpRequest) {
        String clientHost = httpRequest.getHeader("X-Client-Host");
        String clientOrigin = httpRequest.getHeader("X-Client-Origin");

        String host = clientHost;
        if (host == null || host.isBlank()) {
            host = httpRequest.getHeader("X-Forwarded-Host");
        }
        if (host == null || host.isBlank()) {
            host = httpRequest.getHeader("Host");
        }

        String proto = "http";
        if (clientOrigin != null && clientOrigin.startsWith("https://")) {
            proto = "https";
        } else {
            String forwardedProto = httpRequest.getHeader("X-Forwarded-Proto");
            if (forwardedProto != null && !forwardedProto.isBlank()) {
                proto = forwardedProto;
            } else if (httpRequest.isSecure()) {
                proto = "https";
            }
        }

        return getRelyingParty(host, proto);
    }

    @SneakyThrows
    public PasskeyRegisterOptionsResponse createRegistrationOptions(User user, HttpServletRequest httpRequest) {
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

        String host = httpRequest.getHeader("X-Forwarded-Host") != null ? httpRequest.getHeader("X-Forwarded-Host") : httpRequest.getHeader("Host");
        String proto = httpRequest.getHeader("X-Forwarded-Proto") != null ? httpRequest.getHeader("X-Forwarded-Proto") : (httpRequest.isSecure() ? "https" : "http");

        try {
            String clientOptionsJson = creationOptions.toCredentialsCreateJson();
            String serverOptionsJson = creationOptions.toJson();
            RedisRegistrationSessionData data = new RedisRegistrationSessionData(user.getId(), serverOptionsJson, host, proto);
            String jsonPayload = objectMapper.writeValueAsString(data);

            // Store in Redis with 5-minute TTL
            stringRedisTemplate.opsForValue().set(REDIS_REG_PREFIX + registrationId, jsonPayload, SESSION_TTL_MINUTES, TimeUnit.MINUTES);

            return PasskeyRegisterOptionsResponse.builder()
                    .registrationId(registrationId)
                    .optionsJson(clientOptionsJson)
                    .build();
        } catch (JsonProcessingException e) {
            throw new AppException(ErrorCode.PASSKEY_REGISTRATION_FAILED, "Failed to serialize WebAuthn registration options to JSON");
        }
    }

    @Transactional
    public UserCredential verifyRegistration(PasskeyRegisterVerifyRequest request, HttpServletRequest httpRequest) throws RegistrationFailedException, IOException {
        String redisKey = REDIS_REG_PREFIX + request.getRegistrationId();
        String jsonPayload = stringRedisTemplate.opsForValue().get(redisKey);
        if (jsonPayload == null) {
            throw new AppException(ErrorCode.PASSKEY_REGISTRATION_FAILED, "Invalid or expired registration session");
        }
        stringRedisTemplate.delete(redisKey);

        RedisRegistrationSessionData sessionData = objectMapper.readValue(jsonPayload, RedisRegistrationSessionData.class);
        User user = userRepository.findById(sessionData.getUserId())
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));

        PublicKeyCredentialCreationOptions creationOptions = PublicKeyCredentialCreationOptions.fromJson(sessionData.getCreationOptionsJson());

        RelyingParty relyingParty = extractRelyingParty(httpRequest);

        PublicKeyCredential<AuthenticatorAttestationResponse, ClientRegistrationExtensionOutputs> pkc =
                PublicKeyCredential.parseRegistrationResponseJson(request.getCredentialJson());

        RegistrationResult result = relyingParty.finishRegistration(FinishRegistrationOptions.builder()
                .request(creationOptions)
                .response(pkc)
                .build());

        String userHandleStr = Base64.getUrlEncoder().withoutPadding().encodeToString(user.getId().toString().getBytes());

        String deviceId = request.getDeviceId() != null && !request.getDeviceId().isBlank()
                ? request.getDeviceId().trim()
                : httpRequest.getHeader("X-Device-Id");

        if (deviceId != null && !deviceId.isBlank()) {
            userCredentialRepository.deleteByDeviceId(deviceId.trim());
        }

        UserCredential credential = UserCredential.builder()
                .user(user)
                .credentialId(result.getKeyId().getId().getBase64Url())
                .publicKey(result.getPublicKeyCose().getBase64Url())
                .signatureCount(result.getSignatureCount())
                .userHandle(userHandleStr)
                .credentialName(request.getCredentialName() != null && !request.getCredentialName().isBlank() ? request.getCredentialName() : "Passkey Device")
                .deviceId(deviceId != null && !deviceId.isBlank() ? deviceId.trim() : null)
                .build();

        return userCredentialRepository.save(credential);
    }

    public PasskeyLoginOptionsResponse createLoginOptions(PasskeyLoginOptionsRequest request, HttpServletRequest httpRequest) {
        RelyingParty relyingParty = extractRelyingParty(httpRequest);

        StartAssertionOptions.StartAssertionOptionsBuilder builder = StartAssertionOptions.builder();

        if (request != null && request.getUsernameOrEmail() != null && !request.getUsernameOrEmail().isBlank()) {
            builder.username(request.getUsernameOrEmail().trim());
        }

        AssertionRequest assertionRequest = relyingParty.startAssertion(builder.build());
        String assertionId = UUID.randomUUID().toString();

        String host = httpRequest.getHeader("X-Forwarded-Host") != null ? httpRequest.getHeader("X-Forwarded-Host") : httpRequest.getHeader("Host");
        String proto = httpRequest.getHeader("X-Forwarded-Proto") != null ? httpRequest.getHeader("X-Forwarded-Proto") : (httpRequest.isSecure() ? "https" : "http");

        try {
            String clientOptionsJson = assertionRequest.toCredentialsGetJson();
            String serverAssertionJson = assertionRequest.toJson();
            RedisAssertionSessionData data = new RedisAssertionSessionData(serverAssertionJson, host, proto);
            String jsonPayload = objectMapper.writeValueAsString(data);

            // Store in Redis with 5-minute TTL
            stringRedisTemplate.opsForValue().set(REDIS_ASSERT_PREFIX + assertionId, jsonPayload, SESSION_TTL_MINUTES, TimeUnit.MINUTES);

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
        String jsonPayload = stringRedisTemplate.opsForValue().get(redisKey);
        if (jsonPayload == null) {
            throw new AppException(ErrorCode.PASSKEY_LOGIN_FAILED, "Invalid or expired assertion session");
        }
        stringRedisTemplate.delete(redisKey);

        RedisAssertionSessionData sessionData = objectMapper.readValue(jsonPayload, RedisAssertionSessionData.class);
        AssertionRequest assertionRequest = AssertionRequest.fromJson(sessionData.getAssertionRequestJson());

        RelyingParty relyingParty = extractRelyingParty(httpRequest);

        PublicKeyCredential<AuthenticatorAssertionResponse, ClientAssertionExtensionOutputs> pkc =
                PublicKeyCredential.parseAssertionResponseJson(request.getCredentialJson());

        AssertionResult result = relyingParty.finishAssertion(FinishAssertionOptions.builder()
                .request(assertionRequest)
                .response(pkc)
                .build());

        if (!result.isSuccess()) {
            throw new AppException(ErrorCode.PASSKEY_LOGIN_FAILED, "Passkey verification failed");
        }

        String credId = result.getCredential().getCredentialId().getBase64Url();
        userCredentialRepository.findByCredentialId(credId).ifPresent(c -> {
            c.setSignatureCount(result.getSignatureCount());
            userCredentialRepository.save(c);
        });

        String username = result.getUsername();
        User user = userRepository.findByUsernameOrEmail(username, username)
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));

        if (!user.isEnabled()) {
            throw new AppException(ErrorCode.UNAUTHORIZED, "Account has been disabled. Please contact administrator.");
        }

        return user;
    }
}
