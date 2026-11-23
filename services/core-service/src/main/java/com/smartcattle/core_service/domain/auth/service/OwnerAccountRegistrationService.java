package com.smartcattle.core_service.domain.auth.service;

import com.smartcattle.core_service.domain.auth.api.OwnerAccountRegistration;
import com.smartcattle.core_service.domain.auth.repository.MailboxProofRepository;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class OwnerAccountRegistrationService implements OwnerAccountRegistration {
    private final MailboxProofRepository proofs;

    @Override
    @Transactional(readOnly = true)
    public boolean isVerifiedSelfRegistration(UUID userId) {
        return userId != null && proofs.selfRegistered(userId);
    }
}
