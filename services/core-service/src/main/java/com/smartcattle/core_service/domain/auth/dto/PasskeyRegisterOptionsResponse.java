package com.smartcattle.core_service.domain.auth.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PasskeyRegisterOptionsResponse {
    private String registrationId;
    private String optionsJson;
}
