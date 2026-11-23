package com.smartcattle.core_service.domain.auth.service;

import com.smartcattle.core_service.domain.auth.api.VerifiedMailboxes;
import com.smartcattle.core_service.domain.auth.repository.MailboxProofRepository;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class VerifiedMailboxService implements VerifiedMailboxes {
    private final MailboxProofRepository proofs;
    @Override public Optional<String> current(UUID userId) { return proofs.verifiedEmail(userId); }
}
