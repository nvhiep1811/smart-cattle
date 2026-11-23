package com.smartcattle.core_service.integration.push;

import java.util.regex.Pattern;

/** Opaque format validation only, not project/device attestation. */
public final class ExpoPushToken {
    private static final Pattern FORMAT = Pattern.compile("(?:(?:ExponentPushToken|ExpoPushToken)\\[[!-~]{1,200}]|[a-fA-F0-9]{8}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{12})");
    private ExpoPushToken() { }
    public static boolean valid(String token) { return token != null && FORMAT.matcher(token).matches(); }
}
