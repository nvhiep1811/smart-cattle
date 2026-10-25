package com.smartcattle.core_service.integration.operations.vaccination;

import com.smartcattle.core_service.integration.operations.vaccination.VaccinationReviewFixture.Prepared;
import com.smartcattle.core_service.integration.operations.vaccination.VaccinationVerificationFixture.Actor;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

class VaccinationReviewRaceIntegrationTest extends VaccinationReviewFixture {
    @Test void allocationChangeVsAcceptSingleWinner() throws Exception {
        Prepared p=prepared(1);review(p,p.records().getFirst(),"CONFIRMED",200);confirm(p);long version=version(p.owner(),p.session());
        Map<String,Object> amend=Map.of("expectedVersion",version,"reason","Expanded inspection","lateRecordIds",List.of(),
                "allocationChanges",List.of(allocation(p.records().getFirst(),p.lot(),"1",version)),"extendedReviewRecordIds",List.of());
        race(p,amend,"amendments",p.owner(),Map.of("expectedVersion",version,"kind","ACCEPT","reason","Approve independently confirmed input"));
        long amendments=jdbc.queryForObject("SELECT count(*) FROM vaccination_session_resolutions WHERE session_id=? AND kind='AMEND'",Long.class,p.session());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccination_review_cohorts WHERE session_id=?",Long.class,p.session())).isEqualTo(1+amendments);
        assertThat(verification(p.owner(),p.records().getFirst()).path("status").asText()).isEqualTo(amendments==1?"PENDING_REVIEW":"VERIFIED");
    }
    @Test void disputeReviewVsAcceptSingleWinner() throws Exception {
        Prepared p=prepared(1);review(p,p.records().getFirst(),"CONFIRMED",200);confirm(p);long version=version(p.owner(),p.session());
        race(p,reviewBody(p.records().getFirst(),"DISPUTED",version),"reviews",p.reviewer(),Map.of("expectedVersion",version,"kind","ACCEPT","reason","Accept"));
        String status=jdbc.queryForObject("SELECT status FROM vaccination_execution_sessions WHERE id=?",String.class,p.session());
        assertThat(status).isIn("ACCEPTED","DISPUTED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccination_records WHERE execution_session_id=?",Integer.class,p.session())).isEqualTo(1);
    }
    private void race(Prepared p,Map<String,Object> competing,String route,Actor competitor,Map<String,Object> accept) throws Exception {
        CountDownLatch start=new CountDownLatch(1);
        try(var threads=Executors.newFixedThreadPool(2)){
            var a=threads.submit(()->{start.await(10,TimeUnit.SECONDS);return mvc.perform(as(post(path(p.session(),route)),competitor)
                    .header("Idempotency-Key",UUID.randomUUID()).contentType("application/json").content(json.writeValueAsString(competing))).andReturn().getResponse().getStatus();});
            var b=threads.submit(()->{start.await(10,TimeUnit.SECONDS);return mvc.perform(as(post(path(p.session(),"resolutions")),p.owner())
                    .header("Idempotency-Key",UUID.randomUUID()).contentType("application/json").content(json.writeValueAsString(accept))).andReturn().getResponse().getStatus();});
            start.countDown();assertThat(List.of(a.get(30,TimeUnit.SECONDS),b.get(30,TimeUnit.SECONDS))).containsExactlyInAnyOrder(200,409);
        }
    }
}
