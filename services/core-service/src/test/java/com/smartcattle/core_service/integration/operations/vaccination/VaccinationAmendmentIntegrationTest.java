package com.smartcattle.core_service.integration.operations.vaccination;

import com.smartcattle.core_service.integration.operations.vaccination.VaccinationReviewFixture.Prepared;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class VaccinationAmendmentIntegrationTest extends VaccinationReviewFixture {
    @Test void extensionDoesNotEraseAnUnchangedConfirmedReview() throws Exception {
        Prepared p=prepared(1);UUID record=p.records().getFirst();review(p,record,"CONFIRMED",200);
        write(p.owner(),path(p.session(),"amendments"),Map.of("expectedVersion",version(p.owner(),p.session()),"reason","Inspection extended",
                "lateRecordIds",List.of(),"allocationChanges",List.of(),"extendedReviewRecordIds",List.of(record)),200);
        assertThat(verification(p.owner(),record).path("status").asText()).isEqualTo("VERIFIED");
    }
    @Test void lateActualNeedsVersionedAmendment() throws Exception {
        Prepared p=prepared(1);UUID first=p.records().getFirst();review(p,first,"CONFIRMED",200);confirm(p);resolve(p,"ACCEPT",200);
        var sample=read(p.owner(),path(p.session(),"samples")).get(0);
        UUID late=record(p.owner(),p.session());
        assertThat(verification(p.owner(),late).path("status").asText()).isEqualTo("PENDING_REVIEW");
        var body=Map.of("expectedVersion",version(p.owner(),p.session()),"reason","Delayed report reviewed",
                "lateRecordIds",List.of(late),"allocationChanges",List.of(allocation(late,p.lot(),"1",version(p.owner(),p.session()))),
                "extendedReviewRecordIds",List.of(),"movementChanges",List.of(movement(p.lot(),"ISSUE","1",version(p.owner(),p.session()))));
        assertThat(write(p.owner(),path(p.session(),"amendments"),body,200).path("status").asText()).isEqualTo("SUBMITTED");
        assertThat(read(p.owner(),path(p.session(),"samples"))).contains(sample);
        assertThat(verification(p.owner(),first).path("status").asText()).isEqualTo("VERIFIED");
        assertThat(jdbc.queryForObject("SELECT association_kind FROM vaccination_execution_record_links WHERE record_id=?",String.class,late)).isEqualTo("LATE");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccination_review_cohorts WHERE session_id=?",Integer.class,p.session())).isEqualTo(2);
        resolve(p,"ACCEPT",409);review(p,late,"CONFIRMED",200);confirm(p);resolve(p,"ACCEPT",200);
        assertThat(verification(p.owner(),late).path("status").asText()).isEqualTo("VERIFIED");
    }
    @Test void allocationAmendmentInvalidatesOnlyChangedRecord() throws Exception {
        Prepared p=prepared(1);UUID record=p.records().getFirst();review(p,record,"CONFIRMED",200);confirm(p);
        long version=version(p.owner(),p.session());
        write(p.owner(),path(p.session(),"amendments"),Map.of("expectedVersion",version,"reason","Dose corrected",
                "lateRecordIds",List.of(),"allocationChanges",List.of(allocation(record,p.lot(),"0.5",version)),
                "extendedReviewRecordIds",List.of(),"movementChanges",List.of(movement(p.lot(),"RETURN_USABLE","0.5",version))),200);
        assertThat(verification(p.owner(),record).path("status").asText()).isEqualTo("PENDING_REVIEW");
        resolve(p,"ACCEPT",409);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccine_record_allocations WHERE session_id=?",Integer.class,p.session())).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccination_review_decisions WHERE session_id=?",Integer.class,p.session())).isEqualTo(1);
    }
    @Test void cancelledSessionCannotBeReopenedByLateActual() throws Exception {
        Prepared p=prepared(1);confirm(p);resolve(p,"CANCEL",200);UUID late=record(p.owner(),p.session());
        write(p.owner(),path(p.session(),"amendments"),Map.of("expectedVersion",version(p.owner(),p.session()),"reason","Must not reopen",
                "lateRecordIds",List.of(late),"allocationChanges",List.of(),"extendedReviewRecordIds",List.of()),409);
        assertThat(jdbc.queryForObject("SELECT status FROM vaccination_execution_sessions WHERE id=?",String.class,p.session())).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM vaccination_records WHERE id=?",Integer.class,late)).isEqualTo(1);
    }
}
