package com.smartcattle.core_service.domain.farm.repository;

import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Membership-scoped listing queries; live tenant access remains the service's responsibility. */
@Repository
@RequiredArgsConstructor
public class FarmListingQueryRepository {
    private static final String ACTIVE_FROM = " FROM farm_memberships m JOIN farms f ON f.id=m.farm_id WHERE m.user_id=? AND m.status='ACTIVE' AND f.status='ACTIVE'";
    private final JdbcTemplate jdbc;

    public long countActiveForUser(UUID userId) {
        return jdbc.queryForObject("SELECT count(*)"+ACTIVE_FROM,Long.class,userId);
    }

    public List<UUID> findActiveIdsForUser(UUID userId, int size, long offset) {
        return jdbc.query("SELECT f.id"+ACTIVE_FROM+" ORDER BY f.created_at,f.id LIMIT ? OFFSET ?",(r,n)->r.getObject(1,UUID.class),userId,size,offset);
    }
}
