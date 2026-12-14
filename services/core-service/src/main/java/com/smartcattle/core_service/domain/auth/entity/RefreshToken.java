package com.smartcattle.core_service.domain.auth.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "refresh_tokens", indexes = {
    @Index(name = "idx_refresh_token_token", columnList = "token"),
    @Index(name = "idx_refresh_token_user", columnList = "user_id")
})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RefreshToken {
    @Column(nullable = false)
    private long tokenVersion;
    @Column(name = "authentication_generation", nullable = false)
    private long authenticationGeneration;

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    /** Domain-separated SHA-256 digest only. Never assign the bearer credential to an entity. */
    @Column(nullable = false, unique = true, length = 512, updatable = false)
    private String token;

    @Column(name = "expiry_date", nullable = false)
    private Instant expiryDate;

    @Builder.Default
    @Column(name = "family_id", nullable = false)
    private UUID familyId = UUID.randomUUID();

    @Builder.Default
    @Column(nullable = false)
    private boolean revoked = false;

    @Builder.Default
    @Column(nullable = false)
    private boolean persistent = true;

    @Builder.Default
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    /** Browser of the request that issued this row (SessionDevice), shown in the session list. */
    @Column(name = "user_agent", length = 160)
    private String userAgent;

    /** Coarse network prefix only (IPv4 /24, IPv6 /48); never the full address. */
    @Column(name = "ip_prefix", length = 64)
    private String ipPrefix;

    /** When the session (family) first signed in; carried across rotation. Null on rows from before V266. */
    @Column(name = "signed_in_at")
    private Instant signedInAt;
}
