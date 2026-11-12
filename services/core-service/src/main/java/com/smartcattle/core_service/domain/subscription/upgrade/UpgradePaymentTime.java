package com.smartcattle.core_service.domain.subscription.upgrade;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Parses time, not signatures. Caller must first establish authenticated payment evidence. */
@Component
@RequiredArgsConstructor
class UpgradePaymentTime {
    private static final DateTimeFormatter LOCAL=DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss").withResolverStyle(ResolverStyle.STRICT);
    private final UpgradePaymentTimeProperties properties;
    record Resolved(Instant at,String zone) { }

    Optional<Resolved> parse(String channel,String raw) {
        if (raw==null || raw.isEmpty() || raw.length()>64) return Optional.empty();
        try { return Optional.of(new Resolved(OffsetDateTime.parse(raw).toInstant(),"OFFSET")); }
        catch (DateTimeException noOffset) { /* No host timezone fallback. */ }
        String configured=properties.localZones().get(channel);
        if (configured==null) return Optional.empty();
        try {
            LocalDateTime local=LocalDateTime.parse(raw,LOCAL);
            var offsets=ZoneId.of(configured).getRules().getValidOffsets(local);
            if (offsets.size()!=1) return Optional.empty();
            return Optional.of(new Resolved(local.toInstant(offsets.getFirst()),configured));
        } catch (DateTimeException invalid) { return Optional.empty(); }
    }
}
