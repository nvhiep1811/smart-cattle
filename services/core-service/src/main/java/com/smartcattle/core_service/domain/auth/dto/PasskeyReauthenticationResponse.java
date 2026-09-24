package com.smartcattle.core_service.domain.auth.dto;

import java.time.Instant;
import lombok.Builder;
import lombok.Value;

@Value
@Builder
public class PasskeyReauthenticationResponse {
    String proof;
    Instant expiresAt;
}
