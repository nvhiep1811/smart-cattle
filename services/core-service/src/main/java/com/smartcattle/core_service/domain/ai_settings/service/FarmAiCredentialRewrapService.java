package com.smartcattle.core_service.domain.ai_settings.service;

import com.smartcattle.core_service.domain.ai_settings.dto.FarmAiDtos.RewrapSummary;
import com.smartcattle.core_service.domain.ai_settings.repository.FarmAiRepository;
import com.smartcattle.core_service.integration.ai.credentials.FarmAiCredentialCipher;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service @RequiredArgsConstructor
public class FarmAiCredentialRewrapService {
    private final FarmAiRepository repository;
    private final FarmAiCredentialCipher cipher;
    public RewrapSummary rewrapBatch(int limit) {
        if (limit < 1 || limit > 200 || !cipher.available()) throw new IllegalArgumentException("Invalid credential maintenance");
        var rows = repository.rewrapCandidates(cipher.activeKeyId(), limit);
        int updated = 0;
        for (var row : rows) {
            try (var secret = cipher.decrypt(row.binding(), row.envelope())) {
                if (repository.rewrap(row, cipher.encrypt(row.binding(), secret.value()))) updated++;
            }
        }
        return new RewrapSummary(rows.size(), updated, rows.size() - updated);
    }
}
