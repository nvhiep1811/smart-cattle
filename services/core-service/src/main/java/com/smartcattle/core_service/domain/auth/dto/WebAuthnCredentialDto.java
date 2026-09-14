package com.smartcattle.core_service.domain.auth.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WebAuthnCredentialDto {
    private UUID id;
    private String credentialName;
    private long signatureCount;
    private Instant createdAt;
}
