package com.smartcattle.core_service.common.i18n;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Locale;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Presentation only; never changes the application, email or business-time locale policy. */
public final class UiLocale {
    private static final List<Locale> SUPPORTED = List.of(Locale.ENGLISH, Locale.forLanguageTag("vi"));
    private UiLocale() { }

    public static Locale from(HttpServletRequest request) {
        String header = request.getHeader("Accept-Language");
        if (header == null || header.isBlank()) return Locale.ENGLISH;
        try {
            Locale selected = Locale.lookup(Locale.LanguageRange.parse(header), SUPPORTED);
            return selected == null ? Locale.ENGLISH : selected;
        } catch (IllegalArgumentException invalid) {
            return Locale.ENGLISH;
        }
    }

    public static Locale current() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)
            return from(attributes.getRequest());
        var context = LocaleContextHolder.getLocaleContext();
        return context != null && context.getLocale() != null && "vi".equals(context.getLocale().getLanguage())
                ? Locale.forLanguageTag("vi") : Locale.ENGLISH;
    }
}
