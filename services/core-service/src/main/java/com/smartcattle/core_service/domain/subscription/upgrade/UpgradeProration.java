package com.smartcattle.core_service.domain.subscription.upgrade;

import java.math.BigInteger;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

/** Pure VND arithmetic over recognized paid segments, never current catalog prices. */
public final class UpgradeProration {
    static final long MAX_SAFE_PUBLIC_VND = 9007199254740991L;
    private static final BigInteger NANOS_PER_SECOND = BigInteger.valueOf(1_000_000_000L);

    public record PaidSegment(UUID id, Instant start, Instant end, long recognizedVnd) { }

    public record CreditAllocation(long totalCredit, long appliedCredit, long cashDue, long remainingCredit) { }

    /** Aggregate exactly and round once (HALF_UP) to integral VND. Does not post credit. */
    public long unusedValue(List<PaidSegment> segments, Instant at) {
        if (segments == null || at == null) throw new IllegalArgumentException("Coverage and time are required");
        var sorted = new ArrayList<PaidSegment>(segments.size());
        var ids = new HashSet<UUID>();
        for (PaidSegment segment : segments) {
            if (segment == null || segment.id() == null || segment.start() == null || segment.end() == null
                    || !segment.end().isAfter(segment.start()) || segment.recognizedVnd() < 0
                    || !ids.add(segment.id())) {
                throw new IllegalArgumentException("Invalid or duplicate paid coverage");
            }
            sorted.add(segment);
        }
        sorted.sort(Comparator.comparing(PaidSegment::start));
        BigInteger numerator = BigInteger.ZERO;
        BigInteger denominator = BigInteger.ONE;
        Instant previousEnd = null;
        for (PaidSegment segment : sorted) {
            if (previousEnd != null && segment.start().isBefore(previousEnd)) {
                throw new IllegalArgumentException("Paid coverage overlaps");
            }
            previousEnd = segment.end();
            if (!segment.end().isAfter(at)) continue;
            Instant unusedStart = at.isAfter(segment.start()) ? at : segment.start();
            BigInteger duration = nanos(Duration.between(segment.start(), segment.end()));
            BigInteger remaining = nanos(Duration.between(unusedStart, segment.end()));
            BigInteger contribution = BigInteger.valueOf(segment.recognizedVnd()).multiply(remaining);
            numerator = numerator.multiply(duration).add(contribution.multiply(denominator));
            denominator = denominator.multiply(duration);
            BigInteger gcd = numerator.gcd(denominator);
            numerator = numerator.divide(gcd);
            denominator = denominator.divide(gcd);
        }
        return numerator.shiftLeft(1).add(denominator).divide(denominator.shiftLeft(1)).longValueExact();
    }

    /** A zero cash remainder is an internal credit-funded acceptance, not a fake provider charge. */
    public CreditAllocation allocate(long targetCost, long generatedCredit, long existingCredit) {
        if (targetCost < 0 || generatedCredit < 0 || existingCredit < 0) {
            throw new IllegalArgumentException("VND amounts must not be negative");
        }
        long total = Math.addExact(generatedCredit, existingCredit);
        long applied = Math.min(targetCost, total);
        return new CreditAllocation(total, applied, targetCost - applied, total - applied);
    }

    private static BigInteger nanos(Duration duration) {
        return BigInteger.valueOf(duration.getSeconds()).multiply(NANOS_PER_SECOND)
                .add(BigInteger.valueOf(duration.getNano()));
    }
}
