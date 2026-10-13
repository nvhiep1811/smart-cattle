package com.smartcattle.core_service.domain.geo.repository;

import com.smartcattle.core_service.domain.geo.dto.ProvinceDto;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class ProvinceRepository {
    private final JdbcTemplate jdbc;

    public List<ProvinceDto> list() {
        return jdbc.query("SELECT code, name FROM provinces ORDER BY code",
                (rs, row) -> new ProvinceDto(rs.getString("code"), rs.getString("name")));
    }

    public boolean exists(String code) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM provinces WHERE code = ?)", Boolean.class, code));
    }
}
