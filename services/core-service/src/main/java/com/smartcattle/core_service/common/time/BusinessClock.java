package com.smartcattle.core_service.common.time;

import java.time.LocalDateTime;

/** Business-local clock, distinct from UTC audit/token timestamps. */
public interface BusinessClock {
    LocalDateTime now();
}
