package com.smartcattle.core_service.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("app.farm-creation")
public record FarmCreationProperties(@DefaultValue("false") boolean enabled,
                                     @DefaultValue("5") int maxOwnedFarms) {
    public FarmCreationProperties {
        if (maxOwnedFarms < 1) throw new IllegalArgumentException("Farm ownership limit must be positive");
    }
}
