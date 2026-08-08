package com.smartcattle.core_service.domain.auth.dto;

import lombok.Data;

@Data
public class PasskeyLoginOptionsRequest {
    private String usernameOrEmail;
}
