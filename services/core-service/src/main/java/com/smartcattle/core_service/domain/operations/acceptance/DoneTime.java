package com.smartcattle.core_service.domain.operations.acceptance;

import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * When field work was really done. The field app says when the worker pressed a button (kept in its outbox while
 * there was no signal) and, on every request, what its own clock reads as it sends ({@code X-Device-Time}). A phone's
 * clock may be off, or set by hand: the server never takes a device time as is, it moves it by the skew between the
 * two clocks at sending, then accepts it only within sane bounds — else the server's own time stands, and says so.
 */
@Component
@RequiredArgsConstructor
public class DoneTime {
    /** Header carrying the phone's clock at the moment it sends the request (ISO-8601 instant). */
    public static final String DEVICE_TIME_HEADER = "X-Device-Time";
    /** Clock jitter allowed past the server's now. */
    static final Duration FUTURE_TOLERANCE = Duration.ofMinutes(1);
    /** A hand-in kept longer without signal than this is taken at the server's time. */
    static final Duration MAX_AGE = Duration.ofHours(72);
    /** Work is not done this long before it was planned to start. */
    static final Duration BEFORE_PLAN = Duration.ofHours(12);

    private final OperationsClock clock;

    public static final String DEVICE = "DEVICE", SERVER = "SERVER";

    /**
     * The business time work was done: {@code at}, where it came from, the measured skew (server − device, ms) and,
     * when the device's time was refused, why.
     */
    public record Done(LocalDateTime at, String source, Long skewMs, String refused) {
        public boolean fromDevice() { return DEVICE.equals(source); }
    }

    /** The server's own time: no device time was given (an older app, the web). */
    public Done now() {
        return new Done(clock.now(), SERVER, null, null);
    }

    /**
     * @param deviceDoneAt when the worker acted, by the phone's clock (null: the server's now)
     * @param deviceTime   the {@code X-Device-Time} header (null: no skew correction)
     * @param plannedStart when the work was planned to start (null: unbounded below but for {@link #MAX_AGE})
     */
    public Done resolve(Instant deviceDoneAt, String deviceTime, LocalDateTime plannedStart) {
        if (deviceDoneAt == null) return now();
        Instant serverNow = clock.clock().instant();
        Instant deviceNow = parse(deviceTime);
        Long skewMs = deviceNow == null ? null : Duration.between(deviceNow, serverNow).toMillis();
        Instant corrected = skewMs == null ? deviceDoneAt : deviceDoneAt.plusMillis(skewMs);
        if (corrected.isAfter(serverNow.plus(FUTURE_TOLERANCE))) return refused(skewMs, "in the future");
        if (corrected.isBefore(serverNow.minus(MAX_AGE))) return refused(skewMs, "older than 72 h");
        if (corrected.isAfter(serverNow)) corrected = serverNow;
        LocalDateTime at = LocalDateTime.ofInstant(corrected, clock.clock().getZone());
        if (plannedStart != null && at.isBefore(plannedStart.minus(BEFORE_PLAN)))
            return refused(skewMs, "12 h before the work was planned");
        return new Done(at, DEVICE, skewMs, null);
    }

    /** A device time (a photo taken) moved by the request's skew; null when none or not credible. */
    public LocalDateTime corrected(Instant deviceAt, String deviceTime) {
        if (deviceAt == null) return null;
        Done done = resolve(deviceAt, deviceTime, null);
        return done.fromDevice() ? done.at() : null;
    }

    private Done refused(Long skewMs, String why) {
        return new Done(clock.now(), SERVER, skewMs, why);
    }

    private static Instant parse(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return Instant.parse(value.strip());
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
