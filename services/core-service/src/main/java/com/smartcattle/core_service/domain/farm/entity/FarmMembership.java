package com.smartcattle.core_service.domain.farm.entity;

import com.smartcattle.core_service.domain.auth.entity.User;
import jakarta.persistence.*;
import lombok.*;
import java.time.Instant;
import java.util.UUID;

@Entity @Table(name = "farm_memberships", uniqueConstraints = @UniqueConstraint(columnNames = {"farm_id", "user_id"}))
@Getter @Setter @NoArgsConstructor
public class FarmMembership {
    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "farm_id", nullable = false)
    private Farm farm;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "user_id", nullable = false)
    private User user;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 30)
    private FarmRole farmRole;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 20)
    private Status status = Status.ACTIVE;
    @Column(name = "farm_display_name", length = 150)
    private String farmDisplayName;
    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();
    @Version private long version;
    public enum Status { ACTIVE, DISABLED }
}
