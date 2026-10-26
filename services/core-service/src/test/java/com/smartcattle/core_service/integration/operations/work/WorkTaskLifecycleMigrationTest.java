package com.smartcattle.core_service.integration.operations.work;

import com.smartcattle.core_service.testsupport.database.DedicatedTestDatabase;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.dao.DataIntegrityViolationException;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkTaskLifecycleMigrationTest {
    @Test void upgradesLegacySourcesAndEnforcesStandaloneTenantAndLifecycleConstraints() {
        String url = System.getenv("SPRING_DATASOURCE_URL");
        DedicatedTestDatabase.requireTarget(url);
        var root = new DriverManagerDataSource(url, System.getenv("SPRING_DATASOURCE_USERNAME"),
                System.getenv("SPRING_DATASOURCE_PASSWORD"));
        String schema = "work_lifecycle_" + UUID.randomUUID().toString().replace("-", "");
        assertThat(schema).matches("work_lifecycle_[0-9a-f]{32}");
        try {
            Flyway.configure().dataSource(root).schemas(schema).defaultSchema(schema)
                    .locations("classpath:db/migration").target("58").load().migrate();
            var jdbc = new JdbcTemplate(new DriverManagerDataSource(url + "?currentSchema=" + schema,
                    System.getenv("SPRING_DATASOURCE_USERNAME"), System.getenv("SPRING_DATASOURCE_PASSWORD")));
            UUID user=UUID.randomUUID(), farm=UUID.randomUUID(), member=UUID.randomUUID(), barn=UUID.randomUUID();
            jdbc.update("insert into users(id,username,email,password) values (?,? ,?,'hash')", user,"legacy"+user,user+"@example.test");
            jdbc.update("insert into farms(id,name) values (?,'Legacy farm')",farm);
            jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,'FARM_OWNER','ACTIVE')",member,farm,user);
            jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,'Barn',10,'ACTIVE')",barn,farm);
            UUID feed=UUID.randomUUID(), care=UUID.randomUUID(), vaccine=UUID.randomUUID(), type=UUID.randomUUID();
            jdbc.update("insert into feed_types(id,farm_id,name,unit,reference_price,status) values (?,?,'Hay','kg',1,'ACTIVE')",type,farm);
            jdbc.update("""
                    insert into feeding_schedules(id,farm_id,barn_id,feed_type_id,planned_quantity,scheduled_time,start_date,frequency,status,created_by)
                    values (?,?,?,?,1,'08:00','2026-01-01','DAILY','PLANNED',?)
                    """,feed,farm,barn,type,user);
            jdbc.update("""
                    insert into care_schedules(id,farm_id,barn_id,task_content,scheduled_at,priority,status,created_by)
                    values (?,?,?,'Inspect','2026-01-01 08:00','NORMAL','PLANNED',?)
                    """,care,farm,barn,user);
            jdbc.update("""
                    insert into vaccination_schedules(id,farm_id,target_scope,vaccine_name,prevented_disease,planned_dosage,scheduled_date,status,created_by)
                    values (?,?,'FARM','Vaccine','Disease','1 dose','2026-01-01','PLANNED',?)
                    """,vaccine,farm,user);
            String[] columns={"feeding_schedule_id","care_schedule_id","vaccination_schedule_id"};
            String[] states={"PLANNED","COMPLETED","CANCELLED"};
            UUID[] sources={feed,care,vaccine};
            for(int i=0;i<3;i++) jdbc.update("insert into work_tasks(id,farm_id,"+columns[i]+",scheduled_at,assigned_membership_id,status,created_by) values (?,?,?,'2026-01-01 08:00',?,?,?)",
                    UUID.randomUUID(),farm,sources[i],member,states[i],user);
            var before=jdbc.queryForList("select id,created_at,updated_at,scheduled_at,status from work_tasks order by id");
            Flyway.configure().dataSource(root).schemas(schema).defaultSchema(schema)
                    .locations("classpath:db/migration").load().migrate();
            assertThat(jdbc.queryForList("select column_name from information_schema.columns where table_schema=? and table_name='work_tasks'",String.class,schema))
                    .contains("source_type","version","progress_percent","completed_at");
            assertThat(jdbc.queryForList("select id,created_at,updated_at,scheduled_at,status from work_tasks order by id")).isEqualTo(before);
            assertThat(jdbc.queryForList("select source_type from work_tasks",String.class)).containsExactlyInAnyOrder("FEEDING","CARE","VACCINATION");
            assertThat(jdbc.queryForObject("select progress_percent from work_tasks where status='COMPLETED'",Integer.class)).isEqualTo(100);
            assertThat(jdbc.queryForObject("select count(*) from work_tasks where version=0 and completed_at is null and started_at is null",Integer.class)).isEqualTo(3);
            UUID standalone=UUID.randomUUID();
            jdbc.update("""
                    insert into work_tasks(id,farm_id,scheduled_at,assigned_membership_id,status,created_by,title,due_at,priority)
                    values (?,?,'2026-01-01 08:00',?,'PLANNED',?,'Inspect fence','2026-01-01 09:00','NORMAL')
                    """,standalone,farm,member,user);
            assertThat(jdbc.queryForObject("select source_type from work_tasks where id=?",String.class,standalone)).isEqualTo("STANDALONE");
            for(String invalid : new String[]{"title=null","title='   '","due_at=null","priority=null","due_at='2025-01-01'",
                    "priority='CRITICAL'","status='UNKNOWN'","progress_percent=-1","progress_percent=101","progress_percent=100",
                    "version=-1","status='COMPLETED'","feeding_schedule_id='"+feed+"'"}) {
                assertThatThrownBy(()->jdbc.update("update work_tasks set "+invalid+" where id=?",standalone))
                        .as(invalid).isInstanceOf(DataIntegrityViolationException.class);
            }
            assertThatThrownBy(()->jdbc.update("update work_tasks set care_schedule_id=? where feeding_schedule_id=?",care,feed))
                    .isInstanceOf(DataIntegrityViolationException.class);
            UUID otherFarm=UUID.randomUUID(), otherMember=UUID.randomUUID(), otherUser=UUID.randomUUID();
            jdbc.update("insert into users(id,username,email,password) values (?,?,?,'hash')",otherUser,"other"+otherUser,otherUser+"@example.test");
            jdbc.update("insert into farms(id,name) values (?,'Other')",otherFarm);
            jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,'FARM_OWNER','ACTIVE')",otherMember,otherFarm,otherUser);
            assertThatThrownBy(()->jdbc.update("update work_tasks set assigned_membership_id=? where id=?",otherMember,standalone))
                    .isInstanceOf(DataIntegrityViolationException.class);
        } finally {
            // Only this UUID-generated test schema; application schemas are never cleaned.
            new JdbcTemplate(root).execute("drop schema if exists "+schema+" cascade");
        }
    }
}
