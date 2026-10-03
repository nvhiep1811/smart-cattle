package com.smartcattle.core_service.domain.operations.vaccination.verification;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.CreateLot;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.LotView;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.Unit;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class VaccineLotRepository {
    private final JdbcTemplate jdbc;
    public LotView create(UUID farm, UUID actor, CreateLot request) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO vaccine_lots(id,farm_id,product_code,lot_number,expiry_date,unit,label_dose_reference,
                opened_at,mixed_at,created_by) VALUES (?,?,?,?,?,?,?,?,?,?)
                """, id, farm, request.productCode().trim(), request.lotNumber().trim(), request.expiryDate(),
                request.unit().name(), request.labelDoseReference().trim(), request.openedAt(), request.mixedAt(), actor);
        return get(farm, id);
    }
    public LotView get(UUID farm, UUID id) {
        return jdbc.query("SELECT * FROM vaccine_lots WHERE farm_id=? AND id=?", (row, index) -> view(row), farm, id)
                .stream().findFirst().orElseThrow(OperationsNotFoundException::new);
    }
    public PageResponse<LotView> list(UUID farm, int page, int size) {
        PageResponse.validate(page, size);
        long total = jdbc.queryForObject("SELECT count(*) FROM vaccine_lots WHERE farm_id=?", Long.class, farm);
        return PageResponse.of(jdbc.query("SELECT * FROM vaccine_lots WHERE farm_id=? ORDER BY created_at,id LIMIT ? OFFSET ?",
                (row, index) -> view(row), farm, size, (long) page * size), page, size, total);
    }
    static LotView view(ResultSet row) throws SQLException {
        return new LotView(row.getObject("id", UUID.class), row.getObject("farm_id", UUID.class), row.getString("product_code"),
                row.getString("lot_number"), row.getObject("expiry_date", LocalDate.class), Unit.valueOf(row.getString("unit")),
                row.getString("label_dose_reference"), row.getObject("opened_at", LocalDateTime.class), row.getObject("mixed_at", LocalDateTime.class));
    }
}
