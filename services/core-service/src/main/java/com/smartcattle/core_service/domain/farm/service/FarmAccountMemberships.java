package com.smartcattle.core_service.domain.farm.service;

import com.smartcattle.core_service.domain.auth.api.AccountMemberships;
import com.smartcattle.core_service.domain.auth.api.AuthMembershipView;
import com.smartcattle.core_service.domain.farm.repository.FarmMembershipRepository;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Farm owns membership persistence and its response mapping; no filtering or authority inference. */
@Component
@RequiredArgsConstructor
public class FarmAccountMemberships implements AccountMemberships {
    private final FarmMembershipRepository memberships;

    @Override
    @Transactional(readOnly = true)
    public List<AuthMembershipView> listForUser(UUID userId) {
        return memberships.findByUserId(userId).stream()
                .map(membership -> new AuthMembershipView(membership.getId(), membership.getFarm().getId(),
                        membership.getFarm().getName(), membership.getFarmRole().name(),
                        membership.getStatus().name(), membership.getFarm().getStatus().name()))
                .toList();
    }
}
