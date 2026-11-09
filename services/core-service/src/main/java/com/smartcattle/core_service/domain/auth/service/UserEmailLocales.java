package com.smartcattle.core_service.domain.auth.service;

import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.integration.email.EmailRecipientLocales;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Optional;

/** Emails follow the language the recipient picked in the apps (users.locale), matched by address. */
@Component
@RequiredArgsConstructor
class UserEmailLocales implements EmailRecipientLocales {
    private final UserRepository users;

    @Override
    public Optional<Locale> of(String recipient) {
        if (recipient == null || recipient.isBlank()) return Optional.empty();
        // Addresses are stored lower-case (registration and invitations normalise them), so the unique index serves.
        return users.findLocaleByEmail(recipient.trim().toLowerCase(Locale.ROOT)).map(Locale::forLanguageTag);
    }
}
