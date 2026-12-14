package com.smartcattle.core_service.domain.auth.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SessionDeviceTest {

    @Test void ipv4KeepsOnlyTheNetworkPart() {
        assertThat(SessionDevice.maskIp("203.113.45.7")).isEqualTo("203.113.45.x");
    }

    @Test void ipv6KeepsOnlyTheFirst48Bits() {
        assertThat(SessionDevice.maskIp("2001:db8:85a3::8a2e:370:7334")).isEqualTo("2001:db8:85a3::/48");
    }

    @Test void unknownOrMalformedAddressIsDropped() {
        assertThat(SessionDevice.maskIp("unknown")).isNull();
        assertThat(SessionDevice.maskIp(null)).isNull();
        assertThat(SessionDevice.maskIp("example.com")).isNull();
        assertThat(SessionDevice.maskIp("999.1.1.1")).isNull();
    }

    @Test void userAgentIsTrimmedCleanedAndCapped() {
        assertThat(SessionDevice.cleanUserAgent("  Mozilla/5.0\r\n(Mac)  ")).isEqualTo("Mozilla/5.0 (Mac)");
        assertThat(SessionDevice.cleanUserAgent("a".repeat(400))).hasSize(SessionDevice.USER_AGENT_MAX);
        assertThat(SessionDevice.cleanUserAgent("   ")).isNull();
        assertThat(SessionDevice.cleanUserAgent(null)).isNull();
    }

    @Test void readerOutsideARequestKnowsNothing() {
        assertThat(new SessionDeviceReader(null).current()).isEqualTo(SessionDevice.UNKNOWN);
    }
}
