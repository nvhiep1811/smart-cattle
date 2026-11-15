package com.smartcattle.core_service.domain.agent.dialogue;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.cattle.api.CattleCodeLookup;
import com.smartcattle.core_service.domain.cattle.api.CattleCodeLookup.Candidate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

@Component
@RequiredArgsConstructor
public class AgentCattleCodeResolver {
    private final CattleCodeLookup cattleCodes;

    public UUID resolve(UUID farmId, String exactCode, String sourceText) {
        if (farmId == null || exactCode == null || exactCode.isBlank() || sourceText == null
                || sourceText.length() > 2000) throw unresolved();
        String evidence = AgentDraftSourcePolicy.identityEvidenceText(sourceText);
        List<Candidate> matches = cattleCodes.candidates(farmId, evidence);
        if (matches.size() > 1000) throw unresolved();
        List<Candidate> mentioned = matches.stream().filter(candidate -> Pattern.compile(
                "(?<![A-Za-z0-9_-])" + Pattern.quote(candidate.code()) + "(?![A-Za-z0-9_-])")
                .matcher(evidence).find()).toList();
        if (mentioned.size() != 1 || !mentioned.getFirst().code().equals(exactCode)) throw unresolved();
        return mentioned.getFirst().id();
    }

    private static AppException unresolved() {
        return new AppException(ErrorCode.INVALID_INPUT, "Clarify the cattle code");
    }

}
