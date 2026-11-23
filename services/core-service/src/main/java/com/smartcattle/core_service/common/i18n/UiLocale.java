package com.smartcattle.core_service.common.i18n;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import java.util.IllformedLocaleException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Presentation and AI reply locale policy; never mutates JVM, email or business-time locales.
 * Separates requested BCP-47 tag validation, negotiated UI bundle locale, and allowed AI generation languages.
 */
public final class UiLocale {
    public static final Locale DEFAULT_FALLBACK = Locale.ENGLISH;
    public static final int MAX_HEADER_LENGTH = 512;
    public static final int MAX_TAG_LENGTH = 64;

    private static final Locale VIETNAMESE = Locale.forLanguageTag("vi");
    private static final List<Locale> SUPPORTED = List.of(Locale.ENGLISH, VIETNAMESE);
    private static final Set<String> GENERATION_LANGUAGES = Set.of("en", "vi");

    private UiLocale() { }

    /** The request's shipped language; English is the technical fallback for API and browser callers. */
    public static Locale from(HttpServletRequest request) {
        return fromHeader(request == null ? null : request.getHeader("Accept-Language"));
    }

    public static Locale fromHeader(String header) {
        if (header == null || header.isBlank() || header.length() > MAX_HEADER_LENGTH
                || header.chars().anyMatch(Character::isISOControl)) {
            return DEFAULT_FALLBACK;
        }
        try {
            Locale selected = Locale.lookup(Locale.LanguageRange.parse(header), SUPPORTED);
            return selected == null ? DEFAULT_FALLBACK : selected;
        } catch (IllegalArgumentException invalid) {
            return DEFAULT_FALLBACK;
        }
    }

    /** Parses a single explicit BCP-47 tag using JDK Locale.Builder without collapsing unsupported languages. */
    public static Optional<Locale> parseBcp47Tag(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        String trimmed = raw.trim();
        if (trimmed.length() > MAX_TAG_LENGTH || trimmed.chars().anyMatch(Character::isISOControl)) {
            return Optional.empty();
        }
        try {
            Locale parsed = new Locale.Builder().setLanguageTag(trimmed).build();
            String language = parsed.getLanguage();
            if (language.isEmpty() || "und".equalsIgnoreCase(language)) {
                return Optional.empty();
            }
            return Optional.of(parsed);
        } catch (IllformedLocaleException invalid) {
            return Optional.empty();
        }
    }

    public static Locale requireValidTag(String raw) {
        return parseBcp47Tag(raw)
                .orElseThrow(() -> new AppException(ErrorCode.INVALID_INPUT, "Invalid BCP-47 locale tag"));
    }

    /** Maps any parsed locale onto the supported UI resource-bundle locales (fallback: English). */
    public static Locale bundleLocale(Locale requested) {
        if (requested == null) {
            return DEFAULT_FALLBACK;
        }
        return "vi".equalsIgnoreCase(requested.getLanguage()) ? VIETNAMESE : DEFAULT_FALLBACK;
    }

    /** Maps any parsed locale onto allowed AI generation languages (VI/EN initially; fallback: English). */
    public static String generationLanguage(Locale resolved) {
        if (resolved == null) {
            return DEFAULT_FALLBACK.getLanguage();
        }
        String language = resolved.getLanguage().toLowerCase(Locale.ROOT);
        return GENERATION_LANGUAGES.contains(language) ? language : DEFAULT_FALLBACK.getLanguage();
    }

    /**
     * Explicit validated request tag wins for that Advice request over the negotiated UI locale;
     * valid unsupported tags fall back deterministically to English.
     */
    public static String resolveAdviceLanguage(String requestedTag, Locale uiLocale) {
        if (requestedTag != null && !requestedTag.isBlank()) {
            return generationLanguage(requireValidTag(requestedTag));
        }
        return generationLanguage(bundleLocale(uiLocale));
    }

    public static Locale current() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            return from(attributes.getRequest());
        }
        var context = LocaleContextHolder.getLocaleContext();
        return context == null ? DEFAULT_FALLBACK : bundleLocale(context.getLocale());
    }
}
