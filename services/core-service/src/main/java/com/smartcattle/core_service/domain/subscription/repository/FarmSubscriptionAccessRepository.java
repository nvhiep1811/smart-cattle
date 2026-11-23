package com.smartcattle.core_service.domain.subscription.repository;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.farm.entity.Farm.Status;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class FarmSubscriptionAccessRepository {
    private final JdbcTemplate jdbc;

    public Status farmStatus(UUID farmId) {
        return jdbc.query("SELECT status FROM farms WHERE id=?", (row, index) -> Status.valueOf(row.getString(1)), farmId)
                .stream().findFirst().orElseThrow(() -> new AppException(ErrorCode.FORBIDDEN));
    }
}
