package com.smartcattle.core_service.common.i18n;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.context.i18n.LocaleContextHolder;

import java.time.ZoneId;
import java.util.Locale;
import java.util.TimeZone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UiLocaleNegotiationTest {
    @AfterEach
    void clear() {
        LocaleContextHolder.resetLocaleContext();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "en-US|en|en",
            "en-GB|en|en",
            "vi-VN|vi|vi",
            "VI-vn|vi|vi",
            "fr, vi;q=0.8|vi|vi",
            "vi;q=0.4, en;q=0.9|en|en",
            "ja;q=0.9, en-US;q=0.7, vi;q=0.8|vi|vi",
            "vi;q=0, en;q=1|en|en",
            "vi;q=0|en|en",
            "*|en|en",
            "*, fr;q=0.9|en|en",
            "*, vi;q=0.5|vi|vi",
            "fr|en|en",
            "ja-JP|en|en",
            "''|en|en",
            "   |en|en",
            "en;q=oops|en|en"
    })
    void negotiatesHeadersWithoutFallingBackUnsupportedToVietnamese(String header, String expectedBundle, String expectedGeneration) {
        LocaleContextHolder.setLocale(Locale.JAPANESE);
        ZoneId zoneBefore = ZoneId.systemDefault();
        TimeZone tzBefore = TimeZone.getDefault();

        Locale resolved = UiLocale.fromHeader(header);

        assertThat(resolved.getLanguage()).isEqualTo(expectedBundle);
        assertThat(UiLocale.generationLanguage(resolved)).isEqualTo(expectedGeneration);
        assertThat(LocaleContextHolder.getLocale()).isEqualTo(Locale.JAPANESE);
        assertThat(ZoneId.systemDefault()).isEqualTo(zoneBefore);
        assertThat(TimeZone.getDefault()).isEqualTo(tzBefore);
    }

    @Test
    void separatesRequestedBcp47TagFromBundleFallbackAndRejectsMalformedOrOversizedTags() {
        Locale french = UiLocale.parseBcp47Tag("fr-CA").orElseThrow();
        assertThat(french.toLanguageTag()).isEqualTo("fr-CA");
        assertThat(UiLocale.bundleLocale(french)).isEqualTo(Locale.ENGLISH);
        assertThat(UiLocale.generationLanguage(french)).isEqualTo("en");

        Locale vietnamese = UiLocale.parseBcp47Tag("vi-VN").orElseThrow();
        assertThat(vietnamese.toLanguageTag()).isEqualTo("vi-VN");
        assertThat(UiLocale.bundleLocale(vietnamese).getLanguage()).isEqualTo("vi");
        assertThat(UiLocale.generationLanguage(vietnamese)).isEqualTo("vi");

        assertThat(UiLocale.parseBcp47Tag(null)).isEmpty();
        assertThat(UiLocale.parseBcp47Tag("  ")).isEmpty();
        assertThat(UiLocale.parseBcp47Tag("en_US")).isEmpty();
        assertThat(UiLocale.parseBcp47Tag("not a valid tag!")).isEmpty();
        assertThat(UiLocale.parseBcp47Tag("en-" + "a".repeat(80))).isEmpty();
        assertThat(UiLocale.parseBcp47Tag("und")).isEmpty();
        assertThat(UiLocale.parseBcp47Tag("x-custom")).isEmpty();
        assertThatThrownBy(() -> UiLocale.requireValidTag("bad tag!"))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_INPUT);

        assertThat(UiLocale.fromHeader("en," + "vi;q=0.5,".repeat(120))).isEqualTo(Locale.ENGLISH);
    }

    @Test
    void adviceRequestLocalePrecedenceAndValidationRespectExplicitTagThenUiLocale() {
        Locale viUi = Locale.forLanguageTag("vi");
        Locale enUi = Locale.ENGLISH;

        assertThat(UiLocale.resolveAdviceLanguage("en-US", viUi)).isEqualTo("en");
        assertThat(UiLocale.resolveAdviceLanguage("vi-VN", enUi)).isEqualTo("vi");
        assertThat(UiLocale.resolveAdviceLanguage("fr-FR", viUi)).isEqualTo("en");
        assertThat(UiLocale.resolveAdviceLanguage(null, viUi)).isEqualTo("vi");
        assertThat(UiLocale.resolveAdviceLanguage("  ", enUi)).isEqualTo("en");
        assertThatThrownBy(() -> UiLocale.resolveAdviceLanguage("invalid_tag!", viUi))
                .isInstanceOf(AppException.class);
    }
}
