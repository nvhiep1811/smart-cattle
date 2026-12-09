package com.smartcattle.core_service.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("app.farm-creation")
public record FarmCreationProperties(@DefaultValue("true") boolean enabled) { }
