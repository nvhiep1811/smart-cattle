package com.smartcattle.core_service.domain.business_tool.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.Origin;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.RequesterSnapshot;
import com.smartcattle.core_service.domain.business_tool.spi.ProposalOriginAuthority;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

@Component
final class ProposalOriginRegistry {
    private final Map<Origin, ProposalOriginAuthority> authorities;

    ProposalOriginRegistry(List<ProposalOriginAuthority> owners) {
        var registered = new EnumMap<Origin, ProposalOriginAuthority>(Origin.class);
        for (var owner : owners) {
            if (owner.origin() == null || registered.putIfAbsent(owner.origin(), owner) != null)
                throw new IllegalStateException("Duplicate or undefined proposal origin authority");
        }
        authorities = Map.copyOf(registered);
    }

    void requireCurrent(RequesterSnapshot requester) {
        var owner = requester == null ? null : authorities.get(requester.origin());
        if (owner == null) throw new AppException(ErrorCode.FORBIDDEN);
        owner.requireCurrent(requester);
    }

    Set<Origin> readable(UUID farm) {
        var available = authorities.entrySet().stream().filter(entry -> entry.getValue().readable(farm))
                .map(Map.Entry::getKey).collect(Collectors.toUnmodifiableSet());
        if (available.isEmpty()) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Proposal sources are unavailable");
        return available;
    }

    Set<String> readableClients(Origin origin) {
        var owner = authorities.get(origin);
        return owner == null ? Set.of() : Set.copyOf(owner.readableClients());
    }
}
