package com.smartcattle.core_service.common.i18n;

import java.util.Locale;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.assertj.core.api.Assertions.assertThat;

class UiLocaleTest {
    @AfterEach void clear() { RequestContextHolder.resetRequestAttributes(); LocaleContextHolder.resetLocaleContext(); }

    @ParameterizedTest
    @CsvSource(delimiter='|', value={"|en", "vi-VN|vi", "en-US|en", "fr, vi;q=0.8|vi", "vi;q=0,en;q=1|en", "*|en", "fr|en", "en;q=oops|en"})
    void explicitSupportedPreferencesWinWithoutChangingTheApplicationLocale(String header, String expected) {
        LocaleContextHolder.setLocale(Locale.FRENCH);
        var request = new MockHttpServletRequest(); if (header != null) request.addHeader("Accept-Language", header);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        assertThat(UiLocale.current().getLanguage()).isEqualTo(expected);
        assertThat(LocaleContextHolder.getLocale()).isEqualTo(Locale.FRENCH);
    }
}
