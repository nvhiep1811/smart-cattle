package com.smartcattle.core_service.integration.diagnosis;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;

import com.smartcattle.core_service.integration.diagnosis.DiagnosisAssessmentTestFixture.Actor;
import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase.Readiness;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisImageStorage;
import java.io.ByteArrayInputStream;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties="app.subscription.entitlements.mode=ENFORCE")
@AutoConfigureMockMvc
@Import(AiMeteredAgentHttpTestDatabase.Readiness.class)
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
class DiagnosisImageRevocationIntegrationTest extends DiagnosisAssessmentTestFixture {
    private static final AgentQuotaTestSchema SCHEMA=new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry r) {SCHEMA.bind(r);}
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) {SCHEMA.drop(jdbc);}

    @ParameterizedTest @ValueSource(strings={"membership","user","farm"})
    void revocationCommittedWhileStorageOpensDeniesBeforeFirstByte(String kind) throws Exception {
        UUID id=UUID.fromString(preview(key()).path("id").asString());save(id);clearInvocations(storage,vision);
        CountDownLatch opened=new CountDownLatch(1),release=new CountDownLatch(1);AtomicBoolean closed=new AtomicBoolean();
        when(storage.openPermanent(any(),any(),anyString(),any())).thenAnswer(i -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            opened.countDown();assertThat(release.await(5,TimeUnit.SECONDS)).isTrue();
            return new DiagnosisImageStorage.OpenedImage(new ByteArrayInputStream(PNG){public void close(){closed.set(true);}},"image/png",PNG.length);
        });
        try(var executor=Executors.newVirtualThreadPerTaskExecutor()) {
            var result=executor.submit(() -> mvc.perform(as(get("/diagnoses/{id}/image",id),actor)).andReturn().getResponse());
            assertThat(opened.await(5,TimeUnit.SECONDS)).isTrue();
            switch(kind) {
                case "membership" -> jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?",actor.farm(),actor.user());
                case "user" -> jdbc.update("UPDATE users SET enabled=false WHERE id=?",actor.user());
                case "farm" -> jdbc.update("UPDATE farms SET status='SUSPENDED' WHERE id=?",actor.farm());
                default -> throw new IllegalArgumentException("Unexpected fixture");
            }
            release.countDown();var response=result.get(5,TimeUnit.SECONDS);
            assertThat(response.getStatus()).isEqualTo(403);assertThat(response.getContentType()).contains("json");
            assertThat(response.getContentAsString()).doesNotContain("imageObjectKey","farms/");assertThat(closed).isTrue();
            verifyNoInteractions(vision);
        } finally {release.countDown();}
    }
    @Test void workerMayReadTerminalCattleHistoryWithoutNewAiUsage() throws Exception {
        UUID id=UUID.fromString(preview(key()).path("id").asString());save(id);
        Actor worker=owner();jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role,status) VALUES (?,?,?,'FIELD_WORKER','ACTIVE')",UUID.randomUUID(),actor.farm(),worker.user());
        Actor reader=new Actor(worker.user(),actor.farm(),worker.bearer());
        jdbc.update("UPDATE cattle SET status='EXITED' WHERE id=?",cow);
        jdbc.update("UPDATE service_plans SET entitlement_policy=?::jsonb,entitlement_policy_revision=entitlement_policy_revision+1 WHERE is_default",
            "{\"schemaVersion\":2,\"capabilities\":[],\"limits\":{\"activeCattle\":50,\"workerSeats\":10,\"aiAgentMonthly\":0,\"aiVisionMonthly\":0}}");
        clearInvocations(vision,storage);
        when(storage.openPermanent(any(),any(),anyString(),any())).thenAnswer(i -> new DiagnosisImageStorage.OpenedImage(new ByteArrayInputStream(PNG),"image/png",PNG.length));
        var response=mvc.perform(as(get("/diagnoses/{id}/image",id).param("download","true"),reader)).andExpect(status().isOk()).andReturn().getResponse();
        assertThat(response.getContentAsByteArray()).containsExactly(PNG);
        assertThat(response.getHeader("Content-Disposition")).startsWith("attachment");
        assertThat(jdbc.queryForObject("SELECT sum(used) FROM farm_ai_usage_buckets WHERE farm_id=? AND meter='VISION'",Long.class,actor.farm())).isEqualTo(1);
        verifyNoInteractions(vision);
    }
    @Test void revocationAfterFinalGrantMayFinishButNextRequestIsDenied() throws Exception {
        UUID id=UUID.fromString(preview(key()).path("id").asString());save(id);clearInvocations(storage,vision);
        AtomicInteger reads=new AtomicInteger();
        when(storage.openPermanent(any(),any(),anyString(),any())).thenAnswer(i -> new DiagnosisImageStorage.OpenedImage(
            new ByteArrayInputStream(PNG) {
                public synchronized int read(byte[] b,int offset,int len) {
                    if(len>0 && pos>=8 && reads.incrementAndGet()==1) jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?",actor.farm(),actor.user());
                    return super.read(b,offset,len);
                }
            },"image/png",PNG.length));
        var response=mvc.perform(as(get("/diagnoses/{id}/image",id),actor)).andExpect(status().isOk()).andReturn().getResponse();
        assertThat(response.getContentAsByteArray()).containsExactly(PNG);
        mvc.perform(as(get("/diagnoses/{id}/image",id),actor)).andExpect(status().isForbidden());
        verify(storage,times(1)).openPermanent(any(),any(),anyString(),any());verifyNoInteractions(vision);
    }
    @Test void thirdActorTransferDeniedWhileTwoStreamsAreStillOwned() throws Exception {
        UUID id=UUID.fromString(preview(key()).path("id").asString());save(id);
        CountDownLatch entered=new CountDownLatch(2),release=new CountDownLatch(1);
        when(storage.openPermanent(any(),any(),anyString(),any())).thenAnswer(i -> {
            entered.countDown();assertThat(release.await(8,TimeUnit.SECONDS)).isTrue();
            return new DiagnosisImageStorage.OpenedImage(new ByteArrayInputStream(PNG),"image/png",PNG.length);
        });
        try(var executor=Executors.newVirtualThreadPerTaskExecutor()) {
            var one=executor.submit(() -> mvc.perform(as(get("/diagnoses/{id}/image",id),actor)).andReturn().getResponse());
            var two=executor.submit(() -> mvc.perform(as(get("/diagnoses/{id}/image",id),actor)).andReturn().getResponse());
            assertThat(entered.await(5,TimeUnit.SECONDS)).isTrue();
            mvc.perform(as(get("/diagnoses/{id}/image",id),actor)).andExpect(status().isTooManyRequests());
            release.countDown();assertThat(one.get(5,TimeUnit.SECONDS).getStatus()).isEqualTo(200);assertThat(two.get(5,TimeUnit.SECONDS).getStatus()).isEqualTo(200);
            mvc.perform(as(get("/diagnoses/{id}/image",id),actor)).andExpect(status().isOk());
        } finally {release.countDown();}
    }
}
