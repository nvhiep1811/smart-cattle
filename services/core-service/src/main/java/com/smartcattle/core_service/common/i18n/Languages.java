package com.smartcattle.core_service.common.i18n;

import java.util.List;
import java.util.Locale;

/**
 * Languages the apps ship ("vi" is the source, "en" the translation) and the match for an Accept-Language
 * header. Anything unshipped (th, fr, a malformed header) answers in the fallback, never in a guess.
 */
public final class Languages {
    public static final String SOURCE = "vi";
    private static final List<Locale> SHIPPED = List.of(Locale.forLanguageTag("vi"), Locale.ENGLISH);

    private Languages() {
    }

    public static String match(String acceptLanguage, String fallback) {
        if (acceptLanguage == null || acceptLanguage.isBlank()) return fallback;
        try {
            Locale match = Locale.lookup(Locale.LanguageRange.parse(acceptLanguage), SHIPPED);
            return match == null ? fallback : match.getLanguage();
        } catch (IllegalArgumentException malformed) {
            return fallback;
        }
    }
}
