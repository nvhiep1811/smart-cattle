package com.smartcattle.core_service.domain.auth.service;

import java.util.concurrent.CompletableFuture;

/** Token must leave the server only through an out-of-band delivery channel. */
public interface PasswordResetDelivery {
    boolean available();
    CompletableFuture<Void> send(String email, String token);
}
