package com.smartcattle.core_service.common.command;

/** The command owner decides whether its legacy missing response can be reconstructed. */
public enum CommandReplayPolicy {
    ALLOW_DOMAIN_RECOVERY,
    REQUIRE_STORED_RESPONSE
}
