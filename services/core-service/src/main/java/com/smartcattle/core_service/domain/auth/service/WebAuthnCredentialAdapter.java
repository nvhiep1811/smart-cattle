package com.smartcattle.core_service.domain.auth.service;

import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.entity.WebAuthnCredential;
import com.smartcattle.core_service.domain.auth.repository.WebAuthnCredentialRepository;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.yubico.webauthn.CredentialRepository;
import com.yubico.webauthn.RegisteredCredential;
import com.yubico.webauthn.data.ByteArray;
import com.yubico.webauthn.data.PublicKeyCredentialDescriptor;
import com.yubico.webauthn.data.PublicKeyCredentialType;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.Collectors;

@Component
@RequiredArgsConstructor
public class WebAuthnCredentialAdapter implements CredentialRepository {

    private final UserRepository userRepository;
    private final WebAuthnCredentialRepository webAuthnCredentialRepository;

    @Override
    @SneakyThrows
    public Set<PublicKeyCredentialDescriptor> getCredentialIdsForUsername(String username) {
        Optional<User> userOpt = userRepository.findByUsernameOrEmail(username, username);
        if (userOpt.isEmpty()) {
            return Collections.emptySet();
        }

        return webAuthnCredentialRepository.findByUser(userOpt.get()).stream()
                .map(cred -> {
                    try {
                        return PublicKeyCredentialDescriptor.builder()
                                .id(ByteArray.fromBase64Url(cred.getCredentialId()))
                                .type(PublicKeyCredentialType.PUBLIC_KEY)
                                .build();
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                })
                .collect(Collectors.toSet());
    }

    @Override
    @SneakyThrows
    public Optional<ByteArray> getUserHandleForUsername(String username) {
        return userRepository.findByUsernameOrEmail(username, username)
                .map(user -> {
                    try {
                        return ByteArray.fromBase64Url(Base64.getUrlEncoder().withoutPadding().encodeToString(user.getId().toString().getBytes()));
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                });
    }

    @Override
    public Optional<String> getUsernameForUserHandle(ByteArray userHandle) {
        try {
            String userIdStr = new String(userHandle.getBytes());
            UUID userId = UUID.fromString(userIdStr);
            return userRepository.findById(userId).map(u -> u.getUsername());
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    @Override
    @SneakyThrows
    public Optional<RegisteredCredential> lookup(ByteArray credentialId, ByteArray userHandle) {
        String base64UrlId = credentialId.getBase64Url();
        Optional<WebAuthnCredential> credOpt = webAuthnCredentialRepository.findByCredentialId(base64UrlId);
        if (credOpt.isEmpty()) {
            return Optional.empty();
        }

        WebAuthnCredential cred = credOpt.get();
        User user = cred.getUser();
        ByteArray handle = new ByteArray(user.getId().toString().getBytes(StandardCharsets.UTF_8));
        if (!handle.equals(userHandle)) {
            return Optional.empty();
        }

        return Optional.of(RegisteredCredential.builder()
                .credentialId(ByteArray.fromBase64Url(cred.getCredentialId()))
                .userHandle(handle)
                .publicKeyCose(ByteArray.fromBase64Url(cred.getPublicKey()))
                .signatureCount(cred.getSignatureCount())
                .build());
    }

    @Override
    @SneakyThrows
    public Set<RegisteredCredential> lookupAll(ByteArray credentialId) {
        String base64UrlId = credentialId.getBase64Url();
        return webAuthnCredentialRepository.findByCredentialId(base64UrlId)
                .map(cred -> {
                    try {
                        User user = cred.getUser();
                        ByteArray handle = ByteArray.fromBase64Url(Base64.getUrlEncoder().withoutPadding().encodeToString(user.getId().toString().getBytes()));

                        RegisteredCredential regCred = RegisteredCredential.builder()
                                .credentialId(ByteArray.fromBase64Url(cred.getCredentialId()))
                                .userHandle(handle)
                                .publicKeyCose(ByteArray.fromBase64Url(cred.getPublicKey()))
                                .signatureCount(cred.getSignatureCount())
                                .build();
                        return Set.of(regCred);
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                })
                .orElse(Collections.emptySet());
    }
}
