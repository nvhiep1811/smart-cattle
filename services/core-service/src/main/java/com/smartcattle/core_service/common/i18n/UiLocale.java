package com.smartcattle.core_service.common.i18n;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Locale;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Presentation only; never changes the application, email or business-time locale policy. */
public final class UiLocale {
    private UiLocale() { }

    /** The request's shipped language; English is the technical fallback for API and browser callers. */
    public static Locale from(HttpServletRequest request) {
        return Locale.forLanguageTag(Languages.match(request.getHeader("Accept-Language"), "en"));
    }

    public static Locale current() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)
            return from(attributes.getRequest());
        var context = LocaleContextHolder.getLocaleContext();
        return context != null && context.getLocale() != null && "vi".equals(context.getLocale().getLanguage())
                ? Locale.forLanguageTag("vi") : Locale.ENGLISH;
    }
}
