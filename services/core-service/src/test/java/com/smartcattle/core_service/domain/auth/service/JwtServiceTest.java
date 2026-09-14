package com.smartcattle.core_service.domain.auth.service;

import com.smartcattle.core_service.domain.auth.entity.User;
import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class JwtServiceTest {

    @Test
    void generatedTokenDoesNotCarryLegacyRoleClaim() {
        JwtService jwtService = new JwtService();
        ReflectionTestUtils.setField(jwtService, "jwtSecret", "01234567890123456789012345678901");
        ReflectionTestUtils.setField(jwtService, "jwtExpirationMs", 900_000L);

        User user = User.builder()
                .id(UUID.randomUUID())
                .username("worker")
                .email("worker@smartcattle.test")
                .tokenVersion(4L)
                .build();

        Claims claims = jwtService.getClaimsFromToken(jwtService.generateToken(user));

        assertNull(claims.get("role"));
        assertEquals(4L, claims.get("ver", Number.class).longValue());
    }
}
