package com.smartcattle.core_service.integration.operations.work;

import com.smartcattle.core_service.integration.operations.work.WorkTaskTestSupport.Fixture;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.PatchRequest;
import com.smartcattle.core_service.domain.sync.bootstrap.SyncBootstrapService;
import com.smartcattle.core_service.domain.sync.journal.SyncChange.EntityType;
import com.smartcattle.core_service.domain.sync.push.SyncPushService;
import com.smartcattle.core_service.domain.sync.push.SyncPushDtos.Response;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class WorkTaskSyncIntegrationTest extends WorkTaskTestSupport {
    @Autowired SyncPushService push;
    @Autowired SyncBootstrapService bootstrap;
    private final JsonMapper json=JsonMapper.builder().build();
    Fixture f;UUID device;
    @BeforeEach void setup() {
        f=new TransactionTemplate(transactions).execute(tx->fixture());device=UUID.randomUUID();
        jdbc.update("insert into sync_devices(id,user_id,farm_membership_id,installation_id,platform,app_version) values (?,?,?,?,'ANDROID','test')",device,f.worker(),f.workerMember(),UUID.randomUUID());
    }
    @AfterEach void cleanupFixture(){if(f!=null)cleanup(f);}
    private Map<String,Object> operation(UUID operation,UUID task,String type,Map<String,Object> payload) {
        return Map.of("operationId",operation,"type",type,"entityId",task,"payload",payload);
    }
    private Response push(List<Map<String,Object>> operations) {
        return as(f.worker(),()->push.push(f.farm(),json.writeValueAsBytes(Map.of("deviceId",device,"operations",operations))));
    }
    @Test void orderedOfflineCommandsReplayAfterResponseLossWithoutDuplicateEvents() {
        var task=create(f);
        var commands=List.of(operation(UUID.randomUUID(),task.id(),"WORK_TASK_START",Map.of("expectedVersion",0)),
                operation(UUID.randomUUID(),task.id(),"WORK_TASK_PROGRESS",Map.of("expectedVersion",1,"progressPercent",40,"progressNote","Checked north")),
                operation(UUID.randomUUID(),task.id(),"WORK_TASK_COMPLETE",Map.of("expectedVersion",2,"result","Fence repaired")));
        assertThat(push(commands).results()).extracting("status").containsExactly("APPLIED","APPLIED","APPLIED");
        var before=jdbc.queryForMap("select * from work_tasks where id=?",task.id());
        assertThat(push(commands).results()).extracting("status").containsExactly("REPLAYED","REPLAYED","REPLAYED");
        assertThat(jdbc.queryForMap("select * from work_tasks where id=?",task.id())).isEqualTo(before);
        assertThat(before).containsEntry("version",3L).containsEntry("progress_percent",100);
        assertThat(jdbc.queryForObject("select count(*) from sync_change_logs where farm_id=?",Integer.class,f.farm())).isEqualTo(4);
        assertThat(jdbc.queryForObject("select count(*) from sync_push_receipts where farm_id=?",Integer.class,f.farm())).isEqualTo(3);
    }
    @Test void bootstrapAndNewEventsExposeLifecycleAndAssignmentChangeInvalidatesOldSnapshot() {
        var task=create(f);var snapshot=as(f.worker(),()->bootstrap.start(f.farm(),device));
        var page=as(f.worker(),()->bootstrap.page(f.farm(),device,snapshot.snapshotCursor(),100));
        var payload=page.items().stream().filter(i->i.entityType()==EntityType.WORK_TASK).findFirst().orElseThrow().data();
        assertThat(payload.path("sourceType").asString()).isEqualTo("STANDALONE");assertThat(payload.path("title").asString()).isEqualTo("Inspect fence");
        assertThat(payload.has("version")).isTrue();assertThat(payload.path("version").asLong()).isZero();
        assertThat(json.readTree(jdbc.queryForObject("select payload::text from sync_change_logs where farm_id=? and entity_type='WORK_TASK'",String.class,f.farm())).has("version")).isTrue();
        var oldScopes=jdbc.queryForObject("select sync_scope_version from farm_memberships where id=?",Long.class,f.workerMember());
        as(f.owner(),()->lifecycle.patch(f.farm(),task.id(),"reassign",new PatchRequest(0,null,null,false,null,null,null,f.ownerMember())));
        assertThat(jdbc.queryForObject("select sync_scope_version from farm_memberships where id=?",Long.class,f.workerMember())).isEqualTo(oldScopes+1);
        assertThatThrownBy(()->as(f.worker(),()->bootstrap.page(f.farm(),device,snapshot.snapshotCursor(),100))).isInstanceOf(AppException.class);
        var fresh=as(f.worker(),()->bootstrap.start(f.farm(),device));
        assertThat(as(f.worker(),()->bootstrap.page(f.farm(),device,fresh.snapshotCursor(),100)).items()).noneMatch(i->i.entityType()==EntityType.WORK_TASK);
    }
    @Test void replayRechecksAssignmentAndChangedPayloadIsConflict() {
        var task=create(f);UUID op=UUID.randomUUID();var start=operation(op,task.id(),"WORK_TASK_START",Map.of("expectedVersion",0));
        assertThat(push(List.of(start)).results().getFirst().status()).isEqualTo("APPLIED");
        assertThat(push(List.of(operation(op,task.id(),"WORK_TASK_START",Map.of("expectedVersion",1)))).results().getFirst().status()).isEqualTo("CONFLICT");
        as(f.owner(),()->lifecycle.patch(f.farm(),task.id(),"reassign",new PatchRequest(1,null,null,false,null,null,null,f.ownerMember())));
        assertThat(push(List.of(start)).results().getFirst().status()).isEqualTo("REJECTED");
    }
    @Test void malformedBatchDoesNotApplyEarlierCommandsAndRevokedDeviceCannotPush() {
        var task=create(f);var start=operation(UUID.randomUUID(),task.id(),"WORK_TASK_START",Map.of("expectedVersion",0));
        var malformed=operation(UUID.randomUUID(),task.id(),"WORK_TASK_PROGRESS",Map.of("expectedVersion","1","progressPercent",40,"progressNote","Note"));
        assertThatThrownBy(()->push(List.of(start,malformed))).isInstanceOf(AppException.class);
        assertThat(jdbc.queryForObject("select version from work_tasks where id=?",Long.class,task.id())).isZero();
        jdbc.update("update sync_devices set status='REVOKED' where id=?",device);
        assertThatThrownBy(()->push(List.of(start))).isInstanceOf(AppException.class);
    }
    @Test void staleDependentCommandIsConflictAndUnknownTaskIsRejected() {
        var task=create(f);
        var result=push(List.of(operation(UUID.randomUUID(),task.id(),"WORK_TASK_START",Map.of("expectedVersion",0)),
                operation(UUID.randomUUID(),task.id(),"WORK_TASK_PROGRESS",Map.of("expectedVersion",0,"progressPercent",40,"progressNote","Stale")),
                operation(UUID.randomUUID(),UUID.randomUUID(),"WORK_TASK_START",Map.of("expectedVersion",0))));
        assertThat(result.results()).extracting("status").containsExactly("APPLIED","CONFLICT","REJECTED");
        assertThat(jdbc.queryForObject("select version from work_tasks where id=?",Long.class,task.id())).isEqualTo(1);
    }
}
