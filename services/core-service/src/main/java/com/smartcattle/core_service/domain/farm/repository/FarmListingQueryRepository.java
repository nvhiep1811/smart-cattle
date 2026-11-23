package com.smartcattle.core_service.domain.farm.repository;

import com.smartcattle.core_service.domain.auth.api.AuthenticationOrigin;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Filter the trusted membership session before paging/counting; the service still checks tenant access. */
@Repository
@RequiredArgsConstructor
public class FarmListingQueryRepository {
    private static final String ACTIVE_FROM = " FROM farm_memberships m JOIN farms f ON f.id=m.farm_id JOIN users u ON u.id=m.user_id"
            + " WHERE m.user_id=? AND m.status='ACTIVE' AND f.status='ACTIVE' AND u.enabled=true AND u.token_version=?"
            + " AND (m.required_after_authentication_generation IS NULL OR m.required_after_authentication_generation<?)";
    private final JdbcTemplate jdbc;

    public long countActiveForUser(AuthenticationOrigin origin) {
        return jdbc.queryForObject("SELECT count(*)"+ACTIVE_FROM,Long.class,
                origin.userId(),origin.tokenVersion(),origin.generation());
    }

    public List<UUID> findActiveIdsForUser(AuthenticationOrigin origin, int size, long offset) {
        return jdbc.query("SELECT f.id"+ACTIVE_FROM+" ORDER BY f.created_at,f.id LIMIT ? OFFSET ?",(r,n)->r.getObject(1,UUID.class),
                origin.userId(),origin.tokenVersion(),origin.generation(),size,offset);
    }
}
