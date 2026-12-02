package com.smartcattle.core_service.common.phone;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import org.junit.jupiter.api.Test;

class PhoneNumbersTest {
    @Test
    void aVietnameseMobileIsReadHoweverItIsWrittenAndStoredNationally() {
        for (String typed : new String[] {"0912345678", "0912 345 678", "0912.345.678", "(091) 234-5678",
                "+84912345678", "+84 912 345 678", "84912345678", " 0912345678 "})
            assertThat(PhoneNumbers.vnMobile(typed)).as(typed).contains("0912345678");
        for (String prefix : new String[] {"03", "05", "07", "08", "09"})
            assertThat(PhoneNumbers.vnMobile(prefix + "12345678")).isPresent();
    }

    @Test
    void notAVietnameseMobile() {
        for (String typed : new String[] {"123456789", "999999999999999", "0112345678", "0412345678", "0612345678",
                "091234567", "09123456789", "+8491234567", "02633123456", "091234567a", "", "   "})
            assertThat(PhoneNumbers.vnMobile(typed)).as(typed).isEmpty();
        assertThat(PhoneNumbers.vnMobile(null)).isEmpty();
    }

    @Test
    void aRelativesPhoneMayAlsoBeALandline() {
        assertThat(PhoneNumbers.vnPhone("0263 3123 456")).contains("02633123456");
        assertThat(PhoneNumbers.vnPhone("+84 263 3123 456")).contains("02633123456");
        assertThat(PhoneNumbers.vnPhone("0912345678")).contains("0912345678");
        assertThat(PhoneNumbers.vnPhone("0263312345")).isEmpty(); // a landline has 11 digits
    }

    @Test
    void aRegistrationContactIsE164AndA84OneMustBeVietnamese() {
        assertThat(PhoneNumbers.e164("0912 345 678", true)).contains("+84912345678");
        assertThat(PhoneNumbers.e164("+84 912 345 678", false)).contains("+84912345678");
        assertThat(PhoneNumbers.e164("+1 202 555 0123", false)).contains("+12025550123");
        assertThat(PhoneNumbers.e164("+84123456789", false)).isEmpty(); // not a Vietnamese prefix
        assertThat(PhoneNumbers.e164("0912345678", false)).isEmpty(); // a local form outside Vietnam is ambiguous
        assertThat(PhoneNumbers.e164("+0123456789", false)).isEmpty();
        assertThat(PhoneNumbers.e164("+683 4002", false)).contains("+6834002"); // 7 digits (Niue)
        assertThat(PhoneNumbers.e164("+123456", false)).isEmpty(); // fewer than 7 digits
        assertThat(PhoneNumbers.e164(null, true)).isEqualTo(Optional.empty());
    }
}
