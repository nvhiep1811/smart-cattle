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
        return resolveLive(farmId, exactCode, evidence);
    }

    UUID resolve(UUID farmId, String exactCode, AgentDraftContext context) {
        if (farmId == null || exactCode == null || exactCode.isBlank() || context == null) throw unresolved();
        AgentDraftContext.CattleResolution focus = context.resolveCattleFocus();
        if (focus.ambiguous()) throw unresolved();
        if (focus.code() != null) {
            if (!focus.code().equals(exactCode) || focus.id() == null) throw unresolved();
            // Re-verify against current active cattle DB state to catch entity changes during provider I/O.
            List<Candidate> live = cattleCodes.candidates(farmId, focus.code());
            return live.stream()
                    .filter(c -> focus.code().equals(c.code()) && focus.id().equals(c.id()))
                    .map(Candidate::id)
                    .findFirst()
                    .orElseThrow(AgentCattleCodeResolver::unresolved);
        }
        String evidence = AgentDraftSourcePolicy.identityEvidenceText(context.combinedEvidenceText());
        if (evidence.length() > 8000) throw unresolved();
        return resolveLive(farmId, exactCode, evidence);
    }

    private UUID resolveLive(UUID farmId, String exactCode, String evidence) {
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
