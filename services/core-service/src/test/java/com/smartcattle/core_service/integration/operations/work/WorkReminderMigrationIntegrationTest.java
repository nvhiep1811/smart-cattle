package com.smartcattle.core_service.integration.operations.work;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import javax.sql.DataSource;
import java.time.Instant;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class WorkReminderMigrationIntegrationTest {
    @Autowired DataSource dataSource;

    @Test void upgradingV17PreservesInboxAndAllowsReminderBesideAssignment() throws Exception {
        String schema="phase2c_reminder_upgrade_"+UUID.randomUUID().toString().replace("-", "");
        assertThat(schema).matches("phase2c_reminder_upgrade_[0-9a-f]{32}");
        try {
            Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                    .locations("classpath:db/migration").target("17").load().migrate();
            try(var c=dataSource.getConnection();var s=c.createStatement()) {
                String original=c.getSchema();
                try {
                    c.setSchema(schema);
                    s.execute("insert into users(id,username,email,password) values ('00000000-0000-0000-0000-000000000010','legacy','legacy@example.test','preserved-hash')");
                    s.execute("insert into farms(id,name) values ('00000000-0000-0000-0000-000000000020','Farm')");
                    s.execute("""
                            insert into notifications(id,recipient_user_id,farm_id,type,title,content,priority,sent_at,read_at,
                              related_resource_type,related_resource_id)
                            values ('00000000-0000-0000-0000-000000000030','00000000-0000-0000-0000-000000000010',
                              '00000000-0000-0000-0000-000000000020','WORK','Assigned','Existing content','NORMAL',
                              '2026-01-01T00:00:00Z','2026-01-02T00:00:00Z','WORK_TASK','00000000-0000-0000-0000-000000000040'),
                              ('00000000-0000-0000-0000-000000000031','00000000-0000-0000-0000-000000000010',
                              null,'SYSTEM','Platform','Platform content','HIGH','2026-01-01T00:00:00Z',null,null,null)
                            """);
                } finally {c.setSchema(original);}
            }
            Flyway.configure().dataSource(dataSource).schemas(schema).defaultSchema(schema)
                    .locations("classpath:db/migration").load().migrate();
            try(var c=dataSource.getConnection();var s=c.createStatement()) {
                String original=c.getSchema();
                try {
                    c.setSchema(schema);
                    try(var r=s.executeQuery("select * from notifications order by id")) {
                        assertThat(r.next()).isTrue();
                        assertThat(r.getString("content")).isEqualTo("Existing content");
                        assertThat(r.getTimestamp("sent_at").toInstant()).isEqualTo(Instant.parse("2026-01-01T00:00:00Z"));
                        assertThat(r.getTimestamp("read_at").toInstant()).isEqualTo(Instant.parse("2026-01-02T00:00:00Z"));
                        assertThat(r.getObject("reminder_scheduled_at")).isNull();
                        assertThat(r.next()).isTrue();
                        assertThat(r.getString("content")).isEqualTo("Platform content");
                        assertThat(r.getObject("farm_id")).isNull();
                        assertThat(r.getObject("read_at")).isNull();
                        assertThat(r.getObject("reminder_scheduled_at")).isNull();
                        assertThat(r.next()).isFalse();
                    }
                    String insert="""
                            insert into notifications(id,recipient_user_id,farm_id,type,title,content,priority,
                              related_resource_type,related_resource_id,reminder_scheduled_at)
                            values (gen_random_uuid(),'00000000-0000-0000-0000-000000000010','00000000-0000-0000-0000-000000000020',
                              'SCHEDULE','Reminder','Due soon','NORMAL','WORK_TASK','00000000-0000-0000-0000-000000000040','2090-01-02T08:15:00')
                            on conflict do nothing
                            """;
                    assertThat(s.executeUpdate(insert)).isEqualTo(1);
                    assertThat(s.executeUpdate(insert)).isZero();
                    try(var r=s.executeQuery("select count(*) from notifications")) {
                        assertThat(r.next()).isTrue();assertThat(r.getInt(1)).isEqualTo(3);
                    }
                } finally {c.setSchema(original);}
            }
        } finally {
            // Exact locally generated test schema only; never an application schema.
            try(var c=dataSource.getConnection();var s=c.createStatement()) {
                s.execute("DROP SCHEMA IF EXISTS "+schema+" CASCADE");
            }
        }
    }
}
