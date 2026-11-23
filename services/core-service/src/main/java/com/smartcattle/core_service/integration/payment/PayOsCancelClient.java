package com.smartcattle.core_service.integration.payment;

/** Asks payOS to stop accepting payment on a link. Never proof of the outcome; a verified lookup decides. */
public interface PayOsCancelClient {
    void cancel(long orderCode, long expectedAmount);
}
