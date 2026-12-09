package com.smartcattle.core_service.integration.cattle;

import com.smartcattle.core_service.integration.cattle.GrowthCorrectionTestFixture.Actor;

import com.fasterxml.jackson.databind.JsonNode;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import java.io.ByteArrayInputStream;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import static com.smartcattle.core_service.testsupport.catalog.LotFixtures.existingLot;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class GrowthCorrectionDerivedDataIntegrationTest extends GrowthCorrectionTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    private JsonNode list(Actor a,UUID cow) throws Exception {
        return call(as(get("/cattle/"+cow+"/growth-records"),a),null,200).path("items");
    }
    @Test void movingTimeChangesOldAndNewSuccessorsAndPreservesNegativeAdg() throws Exception {
        Actor a=owner(); UUID cow=cattle(a);
        growth(a,cow,"2026-01-31T09:00:00",260);
        UUID id=growth(a,cow,"2026-01-11T09:00:00",220);
        growth(a,cow,"2026-01-21T09:00:00",240);
        correct(a,cow,id,"move",correction("2026-01-26T09:00:00",220,0),200);
        var rows=list(a,cow);
        assertThat(rows.get(0).path("adgKgPerDay").decimalValue()).isEqualByComparingTo("2");
        assertThat(rows.get(1).path("adgKgPerDay").decimalValue()).isEqualByComparingTo("-4");
        assertThat(rows.get(2).path("adgKgPerDay").decimalValue()).isEqualByComparingTo("8");
        UUID same=growth(a,cow,"2026-01-31T10:00:00",265);
        assertThat(call(as(get(route(cow,same)),a),null,200).path("adgKgPerDay").isNull()).isTrue();
    }
    @Test void correctingWeightUpdatesListHistoryReportAndFreshExports() throws Exception {
        Actor a=owner(); UUID cow=cattle(a),id=growth(a,cow,"2026-01-11T09:00:00",220);
        growth(a,cow,"2026-01-21T09:00:00",240);
        byte[] oldExport=export(a,cow,"xlsx");
        correct(a,cow,id,"weight",correction("2026-01-11T09:00:00",210,0),200);
        var rows=list(a,cow);
        assertThat(rows.get(0).path("adgKgPerDay").decimalValue()).isEqualByComparingTo("1");
        assertThat(rows.get(1).path("adgKgPerDay").decimalValue()).isEqualByComparingTo("3");
        var history=call(as(get("/cattle/"+cow+"/history").param("type","GROWTH"),a),null,200);
        assertThat(history.at("/items/0/details/weightKg").decimalValue()).isEqualByComparingTo("210");
        var report=call(as(get("/reports/growth").param("from","2026-01-01").param("to","2026-02-01")
                .param("cattleId",cow.toString()),a),null,200);
        assertThat(report.at("/measurements/items/1/adgKgPerDay").decimalValue()).isEqualByComparingTo("3");
        try(var book=new XSSFWorkbook(new ByteArrayInputStream(export(a,cow,"xlsx")))) {
            assertThat(book.getSheet("Data").getRow(1).getCell(3).getNumericCellValue()).isEqualTo(210);
            assertThat(book.getSheet("Data").getRow(2).getCell(4).getNumericCellValue()).isEqualTo(3);
        }
        try(var book=new XSSFWorkbook(new ByteArrayInputStream(oldExport))) {
            assertThat(book.getSheet("Data").getRow(1).getCell(3).getNumericCellValue()).isEqualTo(220);
        }
        try(var document=Loader.loadPDF(export(a,cow,"pdf"))) {
            assertThat(new PDFTextStripper().getText(document)).contains("210","240");
        }
        var createReceipt=jdbc.queryForObject("select response::text from cattle_command_receipts where farm_id=? and method='POST' and response->>'id'=?",
                String.class,a.farm(),id.toString());
        assertThat(json.readTree(createReceipt).path("weightKg").decimalValue()).isEqualByComparingTo("220");
        assertThat(json.readTree(createReceipt).has("version")).isFalse();
    }
    private byte[] export(Actor a,UUID cow,String format) throws Exception {
        return mvc.perform(as(get("/reports/growth/export").param("from","2026-01-01").param("to","2026-02-01")
                .param("cattleId",cow.toString()).param("format",format),a)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
    }
    @Test void boundaryCorrectionChangesFcrAndMovingItMakesBoundaryMissing() throws Exception {
        Actor a=owner(); UUID batch=existingLot(jdbc, a.farm(), "Batch "+UUID.randomUUID(), "2026-01-01");
        UUID cow=cattle(a,batch); growth(a,cow,"2026-09-01T00:00:00",220);
        UUID end=growth(a,cow,"2026-09-02T00:00:00",240);
        UUID feed=UUID.fromString(call(as(post("/feed-types"),a).header("Idempotency-Key",UUID.randomUUID()),Map.of("name","Feed "+UUID.randomUUID(),"unit","kg","referencePrice",2),201).path("id").asText());
        call(as(post("/daily-feed-logs"),a).header("Idempotency-Key",UUID.randomUUID()),
                Map.of("productionBatchId",batch,"feedTypeId",feed,"actualQuantity",60,"fedAt","2026-09-01T08:00:00"),201);
        var cutover=jdbc.queryForObject("select effective_from from batch_history_cutover",LocalDateTime.class);
        try {
            jdbc.update("update batch_history_cutover set effective_from='2025-01-01'::timestamp");
            call(as(post("/production-batches/"+batch+"/feed-completeness-confirmations"),a).header("Idempotency-Key",UUID.randomUUID()),
                    Map.of("from","2026-09-01T00:00:00","to","2026-09-02T00:00:00","confirmed",true),201);
            String query="/production-batches/"+batch+"/fcr?from=2026-09-01T00:00:00&to=2026-09-02T00:00:00";
            assertThat(call(as(get(query),a),null,200).path("fcr").decimalValue()).isEqualByComparingTo("3");
            correct(a,cow,end,"boundary",correction("2026-09-02T00:00:00",250,0),200);
            assertThat(call(as(get(query),a),null,200).path("fcr").decimalValue()).isEqualByComparingTo("2");
            correct(a,cow,end,"move-boundary",correction("2026-09-03T08:00:00",250,1),200);
            var missing=call(as(get(query),a),null,200);
            assertThat(missing.path("fcr").isNull()).isTrue();
            assertThat(missing.path("reasons").toString()).contains("MISSING_BOUNDARY_WEIGHT").doesNotContain("FEED_NOT_CONFIRMED");
            assertThat(call(as(get(query),worker(a)),null,200)).isEqualTo(missing);
        } finally { jdbc.update("update batch_history_cutover set effective_from=?",cutover); }
    }
    @Test void sameIdUpsertKeepsOpenedSnapshotImmutableAndNewSnapshotFresh() throws Exception {
        Actor a=owner(); UUID cow=cattle(a),id=growth(a,cow,"2026-01-11T09:00:00",220);
        var device=call(as(post("/sync/devices"),a),Map.of("installationId",UUID.randomUUID(),"platform","ANDROID","appVersion","1.0"),200).path("id").asText();
        String cursor=call(as(post("/sync/bootstrap"),a),Map.of("deviceId",device),200).path("snapshotCursor").asText();
        var oldReceipt=correct(a,cow,id,"correct",correction("2026-01-11T09:00:00",230,0),200);
        var oldPage=call(as(get("/sync/bootstrap").param("deviceId",device).param("cursor",cursor).param("limit","100"),a),null,200);
        assertThat(snapshotGrowth(oldPage,id).path("weightKg").decimalValue()).isEqualByComparingTo("220");
        String fresh=call(as(post("/sync/bootstrap"),a),Map.of("deviceId",device),200).path("snapshotCursor").asText();
        var freshPage=call(as(get("/sync/bootstrap").param("deviceId",device).param("cursor",fresh).param("limit","100"),a),null,200);
        assertThat(snapshotGrowth(freshPage,id).path("weightKg").decimalValue()).isEqualByComparingTo("230");
        var payload=json.readTree(jdbc.queryForObject("select payload::text from sync_change_logs where farm_id=? and entity_id=? order by sequence desc limit 1",
                String.class,a.farm(),id));
        assertThat(payload.size()).isEqualTo(6);
        assertThat(payload.has("version")||payload.has("createdBy")||payload.has("adgKgPerDay")||payload.has("reason")).isFalse();
        assertThat(payload.path("id").asText()).isEqualTo(id.toString());
        correct(a,cow,id,"later",correction("2026-01-11T09:00:00",240,1),200);
        assertThat(correct(a,cow,id,"correct",correction("2026-01-11T09:00:00",230,0),200)).isEqualTo(oldReceipt);
        assertThat(call(as(get(route(cow,id)),a),null,200).path("weightKg").decimalValue()).isEqualByComparingTo("240");
    }
    private JsonNode snapshotGrowth(JsonNode page,UUID id) {
        for(var item:page.path("items")) if(item.path("entityId").asText().equals(id.toString())) return item.path("data");
        throw new AssertionError("Growth missing from snapshot");
    }
}
