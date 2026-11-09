package com.smartcattle.core_service.common.i18n;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class LanguagesTest {
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"|vi", "en-US|en", "vi-VN|vi", "fr, en;q=0.8|en", "fr|vi", "*|vi",
            "*, en;q=0.5|en", "vi;q=0, en|en", "en;q=oops|vi"})
    void matchesShippedLanguagesAndOtherwiseKeepsTheCallersFallback(String header, String expected) {
        assertThat(Languages.match(header, "vi")).isEqualTo(expected);
    }
}
