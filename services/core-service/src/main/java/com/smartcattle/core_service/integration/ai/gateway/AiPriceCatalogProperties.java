package com.smartcattle.core_service.integration.ai.gateway;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.util.List;

import static com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.Provider;

/** Optional operator-reviewed reported-token pricing, never a billing ledger or fetched live rate. */
@ConfigurationProperties("app.ai.gateway.pricing")
@ConditionalOnProperty(name = "app.ai.gateway.enabled", havingValue = "true")
public record AiPriceCatalogProperties(List<Price> prices) {
    public AiPriceCatalogProperties {
        prices = prices == null ? List.of() : List.copyOf(prices);
        if (prices.size() > 12 || prices.stream().map(price -> price.provider() + "/" + price.model()).distinct().count() != prices.size())
            throw new IllegalArgumentException("Price catalog must be bounded and unique per provider/model");
    }

    public record Price(Provider provider, String model, String revision, URI sourceUri, Instant verifiedAt,
                        Instant effectiveFrom, Instant effectiveUntil, BigDecimal inputUsdPerMillion,
                        BigDecimal outputUsdPerMillion) {
        public Price {
            if (provider == null || model == null || !model.matches("[A-Za-z0-9._:/-]{1,128}")
                    || revision == null || !revision.matches("[A-Za-z0-9._-]{1,64}")
                    || sourceUri == null || !"https".equals(sourceUri.getScheme()) || sourceUri.getHost() == null
                    || sourceUri.getUserInfo() != null || sourceUri.getRawQuery() != null || sourceUri.getFragment() != null
                    || sourceUri.toASCIIString().length() > 512 || !sourceUri.equals(sourceUri.normalize())
                    || verifiedAt == null || effectiveFrom == null || effectiveUntil == null
                    || !effectiveUntil.isAfter(effectiveFrom) || !effectiveUntil.isAfter(verifiedAt)
                    || !rate(inputUsdPerMillion) || !rate(outputUsdPerMillion))
                throw new IllegalArgumentException("Invalid reviewed model price metadata");
        }

        public boolean currentAt(Instant now) {
            return !now.isBefore(verifiedAt) && !now.isBefore(effectiveFrom) && now.isBefore(effectiveUntil);
        }

        private static boolean rate(BigDecimal value) {
            return value != null && value.signum() >= 0 && value.precision() <= 16
                    && value.scale() >= 0 && value.scale() <= 12;
        }
        @Override public String toString() { return "ReviewedModelPrice[REDACTED]"; }
    }
    @Override public String toString() { return "AiPriceCatalog[configured=" + prices.size() + "]"; }
}
