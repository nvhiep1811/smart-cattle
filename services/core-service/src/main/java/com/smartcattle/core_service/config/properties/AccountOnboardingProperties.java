package com.smartcattle.core_service.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Switch for the account-only registration entry point. */
@ConfigurationProperties("app.account-onboarding")
public record AccountOnboardingProperties(@DefaultValue("true") boolean enabled) { }
