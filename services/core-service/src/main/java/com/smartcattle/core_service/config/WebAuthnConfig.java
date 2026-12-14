package com.smartcattle.core_service.config;

import com.smartcattle.core_service.config.properties.WebAuthnProperties;
import com.smartcattle.core_service.domain.auth.service.WebAuthnCredentialAdapter;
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
    public RelyingParty relyingParty(WebAuthnCredentialAdapter credentialRepository) {
        RelyingPartyIdentity identity = RelyingPartyIdentity.builder()
                .id(rpId)
                .name(rpName)
                .build();

        return RelyingParty.builder()
                .identity(identity)
                .credentialRepository(credentialRepository)
                .origins(origins())
                .build();
    }

    private Set<String> origins() {
        Set<String> origins = WebAuthnProperties.parseOrigins(rpOrigin);
        if (origins.isEmpty()) throw new IllegalStateException("webauthn.rp.origin must list at least one origin");
        return origins;
    }
}
