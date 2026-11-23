package com.smartcattle.core_service.domain.farm.entity;

import jakarta.persistence.*;
import lombok.*;
import java.time.Instant;
import java.util.UUID;

@Entity @Table(name = "farms")
@Getter @Setter @NoArgsConstructor
public class Farm {
    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @Column(nullable = false, length = 150)
    private String name;
    @Column(length = 500)
    private String address;
    @Column(name = "province_code", length = 2)
    private String provinceCode;
    @Column(name = "country_code", length = 2)
    private String countryCode;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 20)
    private Status status = Status.ACTIVE;
    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();
    @Version private long version;
    public enum Status { ACTIVE, PENDING_ACTIVATION, SUSPENDED, CLOSED }
}
