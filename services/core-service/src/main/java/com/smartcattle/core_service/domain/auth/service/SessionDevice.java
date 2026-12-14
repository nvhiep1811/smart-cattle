package com.smartcattle.core_service.domain.auth.service;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.regex.Pattern;

/**
 * Where a sign-in came from, as shown in the account's session list: the browser string and a coarse network
 * prefix. The full address is never stored — IPv4 keeps /24, IPv6 keeps /48.
 */
public record SessionDevice(String userAgent, String ipPrefix) {
    public static final int USER_AGENT_MAX = 160;
    public static final SessionDevice UNKNOWN = new SessionDevice(null, null);

    private static final Pattern IPV4 = Pattern.compile("(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})");
    private static final Pattern IPV6 = Pattern.compile("[0-9A-Fa-f:.]+");

    public static SessionDevice of(String userAgent, String clientIp) {
        return new SessionDevice(cleanUserAgent(userAgent), maskIp(clientIp));
    }

    static String cleanUserAgent(String raw) {
        if (raw == null) return null;
        String cleaned = raw.replaceAll("\\p{Cntrl}+", " ").replaceAll("\\s{2,}", " ").trim();
        if (cleaned.isEmpty()) return null;
        return cleaned.length() > USER_AGENT_MAX ? cleaned.substring(0, USER_AGENT_MAX) : cleaned;
    }

    static String maskIp(String ip) {
        if (ip == null) return null;
        String value = ip.trim();
        var v4 = IPV4.matcher(value);
        if (v4.matches()) {
            for (int i = 1; i <= 4; i++) if (Integer.parseInt(v4.group(i)) > 255) return null;
            return v4.group(1) + "." + v4.group(2) + "." + v4.group(3) + ".x";
        }
        if (value.indexOf(':') < 0 || !IPV6.matcher(value).matches()) return null;
        try {
            // A literal (checked above) is parsed without any DNS lookup.
            byte[] bytes = InetAddress.getByName(value).getAddress();
            if (bytes.length != 16) return null;
            return String.format("%x:%x:%x::/48",
                    ((bytes[0] & 0xff) << 8) | (bytes[1] & 0xff),
                    ((bytes[2] & 0xff) << 8) | (bytes[3] & 0xff),
                    ((bytes[4] & 0xff) << 8) | (bytes[5] & 0xff));
        } catch (UnknownHostException e) {
            return null;
        }
    }
}
