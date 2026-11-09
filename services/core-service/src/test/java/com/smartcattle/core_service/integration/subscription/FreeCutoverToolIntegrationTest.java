package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.testsupport.ai.AiUsageTestDatabase;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Runs the Python-generated SQL against an owned PostgreSQL schema, not a mocked SQL parser. */
class FreeCutoverToolIntegrationTest extends AiUsageTestDatabase {
    @Test void reviewedCutoverIsAtomicIdempotentAndCannotCaptureLaterFarms() throws Exception {
        String sql = generatedSql();
        jdbc.execute(sql);
        assertThat(jdbc.queryForObject("SELECT phase FROM onboarding_policy_cutovers WHERE singleton", String.class))
                .isEqualTo("ACTIVE");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_free_legacy_inventory", Integer.class)).isEqualTo(1);

        UUID later = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Not part of cutover')", later);
        addMember(later, owner, "FARM_OWNER");
        jdbc.execute(sql); // Same manifest replay does not expand the captured set.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_free_legacy_inventory", Integer.class)).isEqualTo(1);
        String expandedSql = generatedSql();
        assertThatThrownBy(() -> jdbc.execute(expandedSql)).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM farm_free_legacy_inventory WHERE farm_id=?", farm))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO farm_free_legacy_inventory(farm_id,owner_user_id,captured_at,manifest_sha256)
                    VALUES (?,?,CURRENT_TIMESTAMP,?)
                """, later, owner, "a".repeat(64))).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE onboarding_policy_cutovers SET phase='LEGACY' WHERE singleton"))
                .isInstanceOf(DataAccessException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM owner_free_allocations", Integer.class)).isZero();
    }

    private String generatedSql() throws Exception {
        var rows = jdbc.query("""
                SELECT f.id,m.user_id FROM farms f JOIN farm_memberships m ON m.farm_id=f.id
                WHERE m.farm_role='FARM_OWNER' ORDER BY f.id
                """, (row, index) -> Map.of("farmId", row.getObject(1, UUID.class).toString(),
                "ownerUserId", row.getObject(2, UUID.class).toString()));
        String payload = JsonMapper.builder().build().writeValueAsString(rows);
        String schema = jdbc.queryForObject("SELECT current_schema()", String.class);
        String script = "import json,sys; from tools.database.account_farm_cutover import build_manifest,render_apply_sql; "
                + "print(render_apply_sql(build_manifest(json.load(sys.stdin),'2026-11-08T00:00:00Z'),sys.argv[1]))";
        Process process = new ProcessBuilder("python", "-c", script, schema)
                .directory(Path.of("").toAbsolutePath().getParent().getParent().toFile())
                .redirectErrorStream(true).start();
        try {
            try (var input = process.getOutputStream()) {
                input.write(payload.getBytes(StandardCharsets.UTF_8));
            }
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertThat(process.waitFor(10, TimeUnit.SECONDS)).isTrue();
            assertThat(process.exitValue()).as("manifest SQL generator must succeed; fixture-only output: %s", output).isZero();
            return output;
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }
}
