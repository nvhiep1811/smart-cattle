package com.smartcattle.core_service.common.i18n;

import java.util.List;
import java.util.Locale;

/**
 * Languages the apps ship ("vi" is the source, "en" the translation) and the match for an Accept-Language
 * header. Anything unshipped (th, fr, a wildcard-only or malformed header) answers in the caller's fallback,
 * never in a guess.
 */
public final class Languages {
    public static final String SOURCE = "vi";
    private static final List<Locale> SHIPPED = List.of(Locale.forLanguageTag("vi"), Locale.ENGLISH);

    private Languages() {
    }

    public static String match(String acceptLanguage, String fallback) {
        if (acceptLanguage == null || acceptLanguage.isBlank()) return fallback;
        try {
            // "*" states no preference, so it must not pick whichever language happens to be listed first.
            var ranges = Locale.LanguageRange.parse(acceptLanguage).stream()
                    .filter(range -> !range.getRange().equals("*")).toList();
            Locale match = Locale.lookup(ranges, SHIPPED);
            return match == null ? fallback : match.getLanguage();
        } catch (IllegalArgumentException malformed) {
            return fallback;
        }
    }
}
