package com.smartcattle.core_service.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Entry-point switch only; never disables an already-activated eligibility cutover. */
@ConfigurationProperties("app.account-onboarding")
public record AccountOnboardingProperties(@DefaultValue("false") boolean enabled) { }
