package com.smartcattle.core_service.domain.notifications.api;

import com.smartcattle.core_service.domain.notifications.api.NotificationEvent.Code;
import java.util.Set;

/** Implement in the producing feature, without depending back on NotificationEvents. */
public interface NotificationResourceAuthority {
    Set<Code> codes();
    boolean isCurrent(NotificationEvent event);
}
