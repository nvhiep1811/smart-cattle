package com.smartcattle.core_service.domain.auth.service;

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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import java.nio.charset.StandardCharsets;

@ExtendWith(MockitoExtension.class)
class PasskeyServiceTest {
    @Mock WebAuthnCredentialAdapter credentialRepository;
    @Mock UserRepository userRepository;
    @Mock WebAuthnCredentialRepository webAuthnCredentialRepository;
    @Mock StringRedisTemplate stringRedisTemplate;
    @Mock ValueOperations<String, String> values;
    @Mock RelyingParty relyingParty;
    @Mock AuthEmailNotices emailNotices;
    @Spy ObjectMapper objectMapper = new ObjectMapper();
    @InjectMocks PasskeyService service;

    private final Map<String, String> sessions = new ConcurrentHashMap<>();
    private User owner;
    private MockHttpServletRequest httpRequest;
    private RelyingParty configuredParty;

    @BeforeEach
    void setUp() {
        owner = User.builder().id(UUID.randomUUID()).username("owner").enabled(true).build();
        httpRequest = new MockHttpServletRequest();
        httpRequest.addHeader("Host", "evil.example");
        configuredParty = RelyingParty.builder()
                .identity(RelyingPartyIdentity.builder().id("cattle.example").name("SmartCattle").build())
                .credentialRepository(credentialRepository)
                .origins(Set.of("https://cattle.example"))
                .build();
        // Stateful Redis boundary: supports both the vulnerable GET/DELETE and atomic consumption.
        lenient().when(stringRedisTemplate.opsForValue()).thenReturn(values);
        lenient().when(values.get(anyString())).thenAnswer(i -> sessions.get(i.getArgument(0)));
        lenient().when(values.getAndDelete(anyString())).thenAnswer(i -> sessions.remove(i.getArgument(0)));
        lenient().when(stringRedisTemplate.delete(anyString())).thenAnswer(i -> sessions.remove(i.getArgument(0)) != null);
        lenient().doAnswer(i -> {
            sessions.put(i.getArgument(0), i.getArgument(1));
            return null;
        }).when(values).set(anyString(), anyString(), eq(Duration.ofMinutes(5)));
        lenient().when(userRepository.findById(owner.getId())).thenReturn(Optional.of(owner));
        lenient().when(userRepository.findByIdForUpdate(owner.getId())).thenReturn(Optional.of(owner));
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void verifyCredentialLookupIsBoundToTheOwnerHandle() {
        var adapter = new WebAuthnCredentialAdapter(userRepository, webAuthnCredentialRepository);
        var id = new ByteArray(new byte[]{1, 2, 3});
        var handle = new ByteArray(owner.getId().toString().getBytes(StandardCharsets.UTF_8));
        var credential = WebAuthnCredential.builder().user(owner)
                .credentialId(id.getBase64Url()).publicKey(id.getBase64Url()).signatureCount(0L).build();
        when(webAuthnCredentialRepository.findByCredentialId(id.getBase64Url())).thenReturn(Optional.of(credential));
        assertTrue(adapter.lookup(id, handle).isPresent());
        assertTrue(adapter.lookup(id, new ByteArray(new byte[]{4, 5, 6})).isEmpty());
    }

    @Test
    void publicLoginDoesNotDiscloseCredentialIdsForAnEnrolledAccount() throws Exception {
        var descriptor = PublicKeyCredentialDescriptor.builder().id(new ByteArray(new byte[]{1, 2, 3})).build();
        lenient().when(credentialRepository.getCredentialIdsForUsername("owner")).thenReturn(Set.of(descriptor));
        when(relyingParty.startAssertion(any())).thenAnswer(i -> configuredParty.startAssertion(i.getArgument(0)));
        for (String hint : List.of("owner", "unknown", "")) {
            var request = new PasskeyLoginOptionsRequest();
            request.setUsernameOrEmail(hint);
            var response = service.createLoginOptions(request, httpRequest);
            var options = objectMapper.readTree(response.getOptionsJson()).path("publicKey");
            assertEquals(0, options.path("allowCredentials").size());
            assertFalse(options.path("challenge").asText().isBlank());
            var stored = objectMapper.readValue(sessions.get("auth:passkey:assert:" + response.getAssertionId()),
                    PasskeyService.RedisAssertionSessionData.class);
            var assertion = AssertionRequest.fromJson(stored.getAssertionRequestJson());
            assertEquals(hint, assertion.getUsername().orElse(""));
            assertEquals(options.path("challenge").asText(),
                    assertion.getPublicKeyCredentialRequestOptions().getChallenge().getBase64Url());
        }
        verifyNoInteractions(credentialRepository);
    }

    @Test
    void publicRelyingPartyHelperCannotTrustCallerSuppliedOrigin() {
        assertSame(relyingParty, service.getRelyingParty("evil.example:443", "https"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"X-Client-Host", "X-Forwarded-Host", "Host"})
    void registrationOptionsIgnoreSpoofedOriginHeaders(String hostHeader) throws Exception {
        spoofHeaders(hostHeader);
        when(relyingParty.startRegistration(any())).thenAnswer(i -> configuredParty.startRegistration(i.getArgument(0)));

        PasskeyRegisterOptionsResponse response = service.createRegistrationOptions(
                owner, httpRequest, Instant.now(), owner.getTokenVersion());

        assertEquals("cattle.example", objectMapper.readTree(response.getOptionsJson()).path("publicKey").path("rp").path("id").asText());
        verify(values).set(eq("auth:passkey:reg:" + response.getRegistrationId()), anyString(), eq(Duration.ofMinutes(5)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"X-Client-Host", "X-Forwarded-Host", "Host"})
    void loginOptionsIgnoreSpoofedOriginHeaders(String hostHeader) throws Exception {
        spoofHeaders(hostHeader);
        when(relyingParty.startAssertion(any())).thenAnswer(i -> configuredParty.startAssertion(i.getArgument(0)));

        PasskeyLoginOptionsResponse response = service.createLoginOptions(null, httpRequest);

        assertEquals("cattle.example", objectMapper.readTree(response.getOptionsJson()).path("publicKey").path("rpId").asText());
        verify(values).set(eq("auth:passkey:assert:" + response.getAssertionId()), anyString(), eq(Duration.ofMinutes(5)));
    }

    @Test
    void registrationRejectsSessionOwnedByAnotherUserBeforeParsingCredential() throws Exception {
        authenticate(User.builder().id(UUID.randomUUID()).username("attacker").build());
        PasskeyRegisterVerifyRequest request = registrationSession();

        AppException error = assertThrows(AppException.class, () -> service.verifyRegistration(request, httpRequest));

        assertEquals(ErrorCode.PASSKEY_REGISTRATION_FAILED, error.getErrorCode());
        verifyNoInteractions(webAuthnCredentialRepository);
        verify(relyingParty, never()).finishRegistration(any());
        verify(userRepository, never()).findById(any());
        assertFalse(sessions.containsKey("auth:passkey:reg:" + request.getRegistrationId()));
    }

    @Test
    void registrationRejectsAChallengeCreatedFromStaleReauthentication() throws Exception {
        authenticate(owner);
        PasskeyRegisterVerifyRequest request = registrationSession(Instant.now().minus(Duration.ofMinutes(6)));

        AppException error = assertThrows(AppException.class, () -> service.verifyRegistration(request, httpRequest));

        assertEquals(ErrorCode.PASSKEY_REGISTRATION_FAILED, error.getErrorCode());
        verifyNoInteractions(webAuthnCredentialRepository);
        verify(relyingParty, never()).finishRegistration(any());
    }

    @Test
    void registrationRejectsChallengeAfterAccountTokenVersionChanges() throws Exception {
        authenticate(owner);
        PasskeyRegisterVerifyRequest request = registrationSession();
        owner.setTokenVersion(owner.getTokenVersion() + 1);

        AppException error = assertThrows(AppException.class, () -> service.verifyRegistration(request, httpRequest));

        assertEquals(ErrorCode.PASSKEY_REGISTRATION_FAILED, error.getErrorCode());
        verify(userRepository).findByIdForUpdate(owner.getId());
        verify(userRepository, never()).findById(owner.getId());
        verifyNoInteractions(webAuthnCredentialRepository);
        verify(relyingParty, never()).finishRegistration(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "anonymous", "unauthenticated", "missing-id"})
    void registrationRequiresAuthenticatedUserPrincipal(String scenario) throws Exception {
        if (scenario.equals("anonymous")) {
            SecurityContextHolder.getContext().setAuthentication(
                    UsernamePasswordAuthenticationToken.authenticated("anonymousUser", null, List.of()));
        } else if (scenario.equals("unauthenticated")) {
            SecurityContextHolder.getContext().setAuthentication(
                    UsernamePasswordAuthenticationToken.unauthenticated(owner, null));
        } else if (scenario.equals("missing-id")) {
            authenticate(User.builder().username("no-id").build());
        }
        PasskeyRegisterVerifyRequest request = registrationSession();

        AppException error = assertThrows(AppException.class, () -> service.verifyRegistration(request, httpRequest));

        assertEquals(ErrorCode.UNAUTHORIZED, error.getErrorCode());
        verifyNoInteractions(webAuthnCredentialRepository);
        verifyNoInteractions(values);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"not-json", "{}", "null", "[]", " "})
    void failedRegistrationConsumesChallengeAtomicallyAndRejectsReplay(String credentialJson) throws Exception {
        authenticate(owner);
        PasskeyRegisterVerifyRequest request = registrationSession();
        request.setCredentialJson(credentialJson);

        AppException invalid = assertThrows(AppException.class, () -> service.verifyRegistration(request, httpRequest));
        assertEquals(ErrorCode.PASSKEY_REGISTRATION_FAILED, invalid.getErrorCode());
        AppException replay = assertThrows(AppException.class, () -> service.verifyRegistration(request, httpRequest));

        assertEquals(ErrorCode.PASSKEY_REGISTRATION_FAILED, replay.getErrorCode());
        verify(values, times(2)).getAndDelete("auth:passkey:reg:" + request.getRegistrationId());
        verify(values, never()).get(anyString());
        verify(stringRedisTemplate, never()).delete(anyString());
        verifyNoInteractions(webAuthnCredentialRepository);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"not-json", "{}", "null", "[]", " "})
    void failedLoginConsumesChallengeAtomicallyAndRejectsReplay(String credentialJson) throws Exception {
        PasskeyLoginVerifyRequest request = new PasskeyLoginVerifyRequest();
        request.setAssertionId("assertion-session");
        request.setCredentialJson(credentialJson);
        AssertionRequest assertion = configuredParty.startAssertion(StartAssertionOptions.builder().build());
        sessions.put("auth:passkey:assert:assertion-session", objectMapper.writeValueAsString(
                new PasskeyService.RedisAssertionSessionData(assertion.toJson(), "evil.example", "https")));

        AppException invalid = assertThrows(AppException.class, () -> service.verifyLogin(request, httpRequest));
        assertEquals(ErrorCode.PASSKEY_LOGIN_FAILED, invalid.getErrorCode());
        AppException replay = assertThrows(AppException.class, () -> service.verifyLogin(request, httpRequest));

        assertEquals(ErrorCode.PASSKEY_LOGIN_FAILED, replay.getErrorCode());
        verify(values, times(2)).getAndDelete("auth:passkey:assert:assertion-session");
        verify(values, never()).get(anyString());
        verify(stringRedisTemplate, never()).delete(anyString());
        verifyNoInteractions(webAuthnCredentialRepository);
    }

    @ParameterizedTest
    @ValueSource(strings = {"body", "header"})
    @SuppressWarnings({"unchecked", "rawtypes"})
    void successfulRegistrationPreservesOtherCredentialsOnSameDevice(String deviceSource) throws Exception {
        authenticate(owner);
        PasskeyRegisterVerifyRequest request = registrationSession();
        if (deviceSource.equals("body")) {
            request.setDeviceId(" shared-device ");
        } else {
            httpRequest.addHeader("X-Device-Id", " shared-device ");
        }
        // Isolate the authenticator boundary, not the service's ownership or persistence logic.
        PublicKeyCredential<AuthenticatorAttestationResponse, ClientRegistrationExtensionOutputs> response = mock(PublicKeyCredential.class);
        RegistrationResult result = mock(RegistrationResult.class);
        when(result.getKeyId()).thenReturn(PublicKeyCredentialDescriptor.builder().id(new ByteArray(new byte[]{1})).build());
        when(result.getPublicKeyCose()).thenReturn(new ByteArray(new byte[]{2}));
        when(result.getSignatureCount()).thenReturn(7L);
        when(relyingParty.finishRegistration(any())).thenReturn(result);
        when(webAuthnCredentialRepository.save(any())).thenAnswer(i -> i.getArgument(0));

        try (MockedStatic<PublicKeyCredential> parser = mockStatic(PublicKeyCredential.class)) {
            parser.when(() -> PublicKeyCredential.parseRegistrationResponseJson("not-json")).thenReturn(response);
            WebAuthnCredential saved = service.verifyRegistration(request, httpRequest);

            assertEquals(owner.getId(), saved.getUser().getId());
            assertEquals("shared-device", saved.getDeviceId());
            assertEquals("AQ", saved.getCredentialId());
            assertEquals("Ag", saved.getPublicKey());
            assertEquals(7L, saved.getSignatureCount());
            verify(userRepository).findByIdForUpdate(owner.getId());
            verify(userRepository, never()).findById(owner.getId());
            verify(webAuthnCredentialRepository).save(saved);
            verify(emailNotices).securityEvent(owner, "PASSKEY_ADDED");
            verifyNoMoreInteractions(webAuthnCredentialRepository);
            AppException replay = assertThrows(AppException.class, () -> service.verifyRegistration(request, httpRequest));
            assertEquals(ErrorCode.PASSKEY_REGISTRATION_FAILED, replay.getErrorCode());
            verify(relyingParty, times(1)).finishRegistration(any());
        }
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void registrationUsesConfiguredVerifierEvenWithSpoofedHeadersAndLegacySessionOrigin() throws Exception {
        authenticate(owner);
        spoofHeaders("X-Client-Host");
        PasskeyRegisterVerifyRequest request = registrationSession();
        PublicKeyCredential<AuthenticatorAttestationResponse, ClientRegistrationExtensionOutputs> response = mock(PublicKeyCredential.class);
        RegistrationFailedException rejected = mock(RegistrationFailedException.class);
        when(relyingParty.finishRegistration(any())).thenThrow(rejected);

        try (MockedStatic<PublicKeyCredential> parser = mockStatic(PublicKeyCredential.class)) {
            parser.when(() -> PublicKeyCredential.parseRegistrationResponseJson("not-json")).thenReturn(response);
            assertSame(rejected, assertThrows(RegistrationFailedException.class,
                    () -> service.verifyRegistration(request, httpRequest)));
        }
        assertFalse(sessions.containsKey("auth:passkey:reg:" + request.getRegistrationId()));
        verifyNoInteractions(webAuthnCredentialRepository);
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void loginUsesConfiguredVerifierEvenWithSpoofedHeadersAndLegacySessionOrigin() throws Exception {
        spoofHeaders("X-Forwarded-Host");
        PasskeyLoginVerifyRequest request = new PasskeyLoginVerifyRequest();
        request.setAssertionId("assertion-session");
        request.setCredentialJson("not-json");
        AssertionRequest assertion = configuredParty.startAssertion(StartAssertionOptions.builder().build());
        sessions.put("auth:passkey:assert:assertion-session", objectMapper.writeValueAsString(
                new PasskeyService.RedisAssertionSessionData(assertion.toJson(), "evil.example", "https")));
        PublicKeyCredential<AuthenticatorAssertionResponse, ClientAssertionExtensionOutputs> response = mock(PublicKeyCredential.class);
        AssertionFailedException rejected = mock(AssertionFailedException.class);
        when(relyingParty.finishAssertion(any())).thenThrow(rejected);

        try (MockedStatic<PublicKeyCredential> parser = mockStatic(PublicKeyCredential.class)) {
            parser.when(() -> PublicKeyCredential.parseAssertionResponseJson("not-json")).thenReturn(response);
            assertSame(rejected, assertThrows(AssertionFailedException.class,
                    () -> service.verifyLogin(request, httpRequest)));
        }
        assertFalse(sessions.containsKey("auth:passkey:assert:assertion-session"));
        verifyNoInteractions(webAuthnCredentialRepository);
    }

    @ParameterizedTest
    @ValueSource(strings = {"session-json", "creation-options"})
    void corruptStoredRegistrationSessionRemainsServerError(String corruptedPart) throws Exception {
        authenticate(owner);
        PasskeyRegisterVerifyRequest request = registrationSession();
        String payload = corruptedPart.equals("session-json") ? "not-json"
                : objectMapper.writeValueAsString(new PasskeyService.RedisRegistrationSessionData(
                        owner.getId(), "not-json", null, null, Instant.now().toEpochMilli(), owner.getTokenVersion()));
        sessions.put("auth:passkey:reg:" + request.getRegistrationId(), payload);

        assertThrows(IOException.class, () -> service.verifyRegistration(request, httpRequest));

        verifyNoInteractions(webAuthnCredentialRepository);
        verify(relyingParty, never()).finishRegistration(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"session-json", "assertion-options"})
    void corruptStoredLoginSessionRemainsServerError(String corruptedPart) throws Exception {
        PasskeyLoginVerifyRequest request = new PasskeyLoginVerifyRequest();
        request.setAssertionId("assertion-session");
        request.setCredentialJson("not-json");
        String payload = corruptedPart.equals("session-json") ? "not-json"
                : objectMapper.writeValueAsString(new PasskeyService.RedisAssertionSessionData("not-json", null, null));
        sessions.put("auth:passkey:assert:assertion-session", payload);

        assertThrows(IOException.class, () -> service.verifyLogin(request, httpRequest));

        verifyNoInteractions(webAuthnCredentialRepository);
        verify(relyingParty, never()).finishAssertion(any());
    }

    private void authenticate(User user) {
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(user, null, List.of()));
    }

    private void spoofHeaders(String hostHeader) {
        httpRequest.addHeader(hostHeader, "evil.example");
        httpRequest.addHeader("X-Client-Origin", "https://evil.example");
        httpRequest.addHeader("X-Forwarded-Proto", "https");
        httpRequest.addHeader("Forwarded", "host=evil.example;proto=https");
    }

    private PasskeyRegisterVerifyRequest registrationSession() throws Exception {
        return registrationSession(Instant.now());
    }

    private PasskeyRegisterVerifyRequest registrationSession(Instant reauthenticatedAt) throws Exception {
        PublicKeyCredentialCreationOptions options = configuredParty.startRegistration(StartRegistrationOptions.builder()
                .user(UserIdentity.builder().name("owner").displayName("Owner")
                        .id(new ByteArray(owner.getId().toString().getBytes(StandardCharsets.UTF_8))).build())
                .build());
        PasskeyRegisterVerifyRequest request = new PasskeyRegisterVerifyRequest();
        request.setRegistrationId("registration-session");
        request.setCredentialJson("not-json");
        sessions.put("auth:passkey:reg:registration-session", objectMapper.writeValueAsString(
                new PasskeyService.RedisRegistrationSessionData(owner.getId(), options.toJson(), "evil.example", "https",
                        reauthenticatedAt.toEpochMilli(), owner.getTokenVersion())));
        return request;
    }
}
