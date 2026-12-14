package com.smartcattle.core_service.domain.subscription.addon;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("app.subscription.addons")
public record AiAddonProperties(@DefaultValue("false") boolean enabled) {}
