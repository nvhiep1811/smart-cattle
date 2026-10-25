package com.smartcattle.core_service.integration.email;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

import java.net.URI;
import java.time.Duration;
import java.time.ZoneId;
import java.time.DateTimeException;
import java.util.Locale;

@ConfigurationProperties("app.email")
public record EmailProperties(String provider, String from, String supportTo, String publicWebOrigin,
                              String defaultLocale, String defaultTimeZone, Outbox outbox) {
    public EmailProperties(String provider, String from, String supportTo, String publicWebOrigin,
                           String defaultLocale, Outbox outbox) {
        this(provider, from, supportTo, publicWebOrigin, defaultLocale, null, outbox);
    }

    @ConstructorBinding
    public EmailProperties {
        provider = provider == null || provider.isBlank() ? "smtp" : provider.trim().toLowerCase(Locale.ROOT);
        from = from == null ? "" : from.trim();
        supportTo = supportTo == null ? "" : supportTo.trim();
        publicWebOrigin = publicWebOrigin == null ? "" : publicWebOrigin.trim();
        // Strip only a valid origin's root slash, never disguise an invalid path/query/fragment.
        if (isPublicWebOrigin(publicWebOrigin) && publicWebOrigin.endsWith("/")) {
            publicWebOrigin = publicWebOrigin.substring(0, publicWebOrigin.length() - 1);
        }
        defaultLocale = defaultLocale == null || defaultLocale.isBlank() ? "vi" : defaultLocale.trim().toLowerCase(Locale.ROOT);
        defaultTimeZone = defaultTimeZone == null || defaultTimeZone.isBlank()
                ? "Asia/Ho_Chi_Minh" : defaultTimeZone.trim();
        try {
            ZoneId.of(defaultTimeZone);
        } catch (DateTimeException ignored) {
            throw new IllegalArgumentException("Invalid email timezone");
        }
        outbox = outbox == null ? new Outbox(false, "", null, 0, null, null, 0) : outbox;
    }

    public String requirePublicWebOrigin() {
        if (!isPublicWebOrigin(publicWebOrigin)) {
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Email public web origin is not configured");
        }
        return publicWebOrigin;
    }

    private static boolean isPublicWebOrigin(String value) {
        try {
            URI uri = URI.create(value);
            return uri.getHost() != null && !uri.getHost().isBlank()
                    && ("https".equalsIgnoreCase(uri.getScheme())
                        || "http".equalsIgnoreCase(uri.getScheme()) && "localhost".equalsIgnoreCase(uri.getHost()))
                    && uri.getRawUserInfo() == null && uri.getRawQuery() == null && uri.getRawFragment() == null
                    && (uri.getRawPath() == null || uri.getRawPath().isEmpty() || "/".equals(uri.getRawPath()));
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    public record Outbox(boolean deliveryEnabled, String encryptionKey, Duration pollDelay,
                         int batchSize, Duration leaseDuration, Duration retryBaseDelay, int maxAttempts) {
        public Outbox {
            encryptionKey = encryptionKey == null ? "" : encryptionKey.trim();
            pollDelay = pollDelay == null ? Duration.ofSeconds(30) : pollDelay;
            batchSize = batchSize == 0 ? 20 : batchSize;
            leaseDuration = leaseDuration == null ? Duration.ofMinutes(1) : leaseDuration;
            retryBaseDelay = retryBaseDelay == null ? Duration.ofSeconds(30) : retryBaseDelay;
            maxAttempts = maxAttempts == 0 ? 5 : maxAttempts;
            if (pollDelay.isNegative() || pollDelay.isZero() || batchSize < 1 || batchSize > 100
                    || leaseDuration.compareTo(Duration.ofSeconds(10)) < 0
                    || leaseDuration.compareTo(Duration.ofMinutes(10)) > 0
                    || retryBaseDelay.isNegative() || retryBaseDelay.isZero()
                    || maxAttempts < 1 || maxAttempts > 20) {
                throw new IllegalArgumentException("Invalid email outbox settings");
            }
        }
    }
}
