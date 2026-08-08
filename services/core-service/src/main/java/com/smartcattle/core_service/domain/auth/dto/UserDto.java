package com.smartcattle.core_service.domain.auth.dto;

import com.smartcattle.core_service.domain.auth.entity.Role;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserDto {
    private UUID id;
    private String username;
    private String email;
    private String displayName;
    private Role role;
    private boolean hasPasskey;
}
