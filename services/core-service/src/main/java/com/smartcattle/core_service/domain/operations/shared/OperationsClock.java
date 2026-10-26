package com.smartcattle.core_service.domain.operations.shared;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import com.smartcattle.core_service.common.time.BusinessClock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class OperationsClock implements BusinessClock {
    private final Clock clock;

    @Autowired
    public OperationsClock(@Value("${operations.business-zone:Asia/Ho_Chi_Minh}") String zone) {
        this(Clock.system(ZoneId.of(zone)));
    }

    public OperationsClock(Clock clock) {
        this.clock = clock;
    }

    public LocalDateTime now() {
        return LocalDateTime.now(clock);
    }

    /** The business-zone clock, also used by Bean Validation for @Past / @PastOrPresent. */
    public Clock clock() {
        return clock;
    }
}
