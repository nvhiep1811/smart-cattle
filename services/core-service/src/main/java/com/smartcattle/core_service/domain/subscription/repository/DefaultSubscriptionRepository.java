package com.smartcattle.core_service.domain.subscription.repository;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.farm.spi.FarmSubscriptionEnrollment;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Legacy signup links still create the first active farm as part of verification. */
@Repository
@RequiredArgsConstructor
public class DefaultSubscriptionRepository implements FarmSubscriptionEnrollment {
    private final JdbcTemplate jdbc;
    private final OwnerFreeTermGrant ownerTerms;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void enroll(UUID farmId) {
        if (farmId == null) throw new AppException(ErrorCode.INVALID_INPUT);
        var owners = jdbc.query("""
                SELECT m.user_id FROM farm_memberships m JOIN farms f ON f.id=m.farm_id
                WHERE f.id=? AND f.status='ACTIVE' AND m.status='ACTIVE' AND m.farm_role='FARM_OWNER'
                """, (row, index) -> row.getObject(1, UUID.class), farmId);
        if (owners.size() != 1) throw new AppException(ErrorCode.FORBIDDEN);
        ownerTerms.grantFreeTerm(owners.getFirst(), farmId);
    }
}
