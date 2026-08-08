package com.smartcattle.core_service.config;

import com.smartcattle.core_service.domain.auth.service.WebAuthnCredentialRepositoryImpl;
import com.yubico.webauthn.RelyingParty;
import com.yubico.webauthn.data.RelyingPartyIdentity;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Set;

@Configuration
public class WebAuthnConfig {

    @Value("${webauthn.rp.id:localhost}")
    private String rpId;

    @Value("${webauthn.rp.name:SmartCattle}")
    private String rpName;

    @Value("${webauthn.rp.origin:http://localhost:5173}")
    private String rpOrigin;

    @Bean
    public RelyingParty relyingParty(WebAuthnCredentialRepositoryImpl credentialRepository) {
        RelyingPartyIdentity identity = RelyingPartyIdentity.builder()
                .id(rpId)
                .name(rpName)
                .build();

        return RelyingParty.builder()
                .identity(identity)
                .credentialRepository(credentialRepository)
                .origins(Set.of(rpOrigin))
                .build();
    }
}
