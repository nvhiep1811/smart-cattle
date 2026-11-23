package com.smartcattle.core_service.integration.email;

import java.util.Locale;
import java.util.Optional;

/** The language an email recipient picked in the apps, if they have an account and picked one. */
public interface EmailRecipientLocales {
    Optional<Locale> of(String recipient);
}
