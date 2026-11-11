package com.smartcattle.core_service.domain.notifications.api;

/** Publish inside the business transaction; no provider IO or inbox-history replay. */
public interface NotificationEvents {
    void publish(NotificationEvent event);
}
