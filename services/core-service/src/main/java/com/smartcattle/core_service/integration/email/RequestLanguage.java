package com.smartcattle.core_service.integration.email;

import com.smartcattle.core_service.common.i18n.Languages;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Locale;

/**
 * The email language a self-service page asked for (Accept-Language), for people who have no account yet,
 * e.g. the farm signup. Outside a web request, or for an unshipped language, the fallback stands.
 */
public final class RequestLanguage {
    private RequestLanguage() {
    }

    public static Locale orElse(String fallbackTag) {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)) {
            return Locale.forLanguageTag(fallbackTag);
        }
        return Locale.forLanguageTag(Languages.match(attributes.getRequest().getHeader("Accept-Language"), fallbackTag));
    }
}
