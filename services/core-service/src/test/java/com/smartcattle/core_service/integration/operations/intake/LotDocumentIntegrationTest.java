package com.smartcattle.core_service.integration.operations.intake;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentProcessingService;
import com.smartcattle.core_service.domain.diagnosis.api.DiagnosisImageStorage;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.integration.ai.VisionClient;
import com.smartcattle.core_service.integration.ai.VisionResult;
import com.smartcattle.core_service.testsupport.attachment.AttachmentProcessingFixtures;
import com.smartcattle.core_service.testsupport.attachment.AttachmentStorageFixture;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.StreamSupport;
import javax.imageio.ImageIO;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Tủ hồ sơ của lô (Phase 3): the worker doing an intake photographs the purchase papers page by page, each page scanned
 * like any farm file, and keeps them as named documents of the intake; once the owner accepts the intake they are the
 * new lot's papers. Pages are kept whole as saved; a document is never deleted, only set aside while the work is open.
 */
@SpringBootTest(properties = {"app.attachments.enabled=true", "app.attachments.storage-max-bytes=4294967296",
        "app.attachments.farm-storage-max-bytes=1073741824", "app.images.intake-photos-per-minute=100000"})
@AutoConfigureMockMvc
@Import({AttachmentStorageFixture.StorageConfig.class, AttachmentProcessingFixtures.ProcessingConfig.class})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class LotDocumentIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();

    @DynamicPropertySource
    static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }

    @AfterAll
    static void dropOwnedSchema(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    static final DateTimeFormatter LOCAL = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired AttachmentProcessingService processing;
    @Autowired OperationsClock clock;
    @Autowired AttachmentStorageFixture.FakeStorage files;
    @Autowired AttachmentProcessingFixtures.FixtureScanner scanner;
    @Autowired AttachmentProcessingFixtures.FixtureValidation validation;
    @MockitoBean VisionClient vision;
    @MockitoBean DiagnosisImageStorage storage;
    record Actor(String token, UUID farm, UUID user, UUID member) { }

    @BeforeEach void reset() { files.reset(); scanner.reset(); validation.unavailable = false; }

    @Test
    void theWorkerKeepsThePurchasePapersAsDocumentsThatBecomeTheNewLotsOnceAccepted() throws Exception {
        Actor a = owner();
        Actor bao = worker(a), stranger = worker(a);
        UUID barn = UUID.randomUUID();
        jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,'Chuồng G',20,'ACTIVE')", barn, a.farm());
        String at = clock.now().withNano(0).format(LOCAL), until = clock.now().plusHours(2).withNano(0).format(LOCAL);
        String task = call(write(post("/intake-orders"), a), new HashMap<>(Map.of("breed", "Brahman lai", "ageMonths", 14,
                "ownTagsUnknown", 1, "barnId", barn, "pricePerHead", 18000000, "scheduledAt", at, "busyUntil", until,
                "assignedMembershipId", bao.member())), 201).path("workTaskId").asText();
        start(bao, task);
        String docs = "/work-tasks/" + task + "/intake/documents";

        // Only the one doing the intake photographs its papers.
        intent(stranger, task, 404);
        intent(a, task, 404);
        UUID p1 = upload(bao, task), p2 = upload(bao, task), p3 = upload(bao, task), p4 = upload(bao, task);

        // A document is kept whole: a name, what kind of paper, its pages in order; never empty.
        call(write(post(docs), bao), Map.of("name", "Hoá đơn", "kind", "INVOICE", "attachmentIds", List.of()), 400);
        call(write(post(docs), bao), Map.of("name", " ", "kind", "INVOICE", "attachmentIds", List.of(p1)), 400);
        call(write(post(docs), bao), Map.of("name", "Hoá đơn", "kind", "RECEIPT", "attachmentIds", List.of(p1)), 400);
        call(write(post(docs), stranger), Map.of("name", "Hoá đơn", "kind", "INVOICE", "attachmentIds", List.of(p1)), 404);
        JsonNode invoice = call(write(post(docs), bao), Map.of("name", "Hoá đơn mua bò", "kind", "INVOICE",
                "attachmentIds", List.of(p1, p2)), 201);
        assertThat(invoice.path("name").asText()).isEqualTo("Hoá đơn mua bò");
        assertThat(invoice.path("lotId").isNull()).isTrue();
        assertThat(StreamSupport.stream(invoice.path("pages").spliterator(), false).map(n -> n.path("attachmentId").asText()))
                .containsExactly(p1.toString(), p2.toString());
        assertThat(invoice.at("/pages/0/downloadPath").asText()).endsWith("/content");
        // A page belongs to one document only.
        call(write(post(docs), bao), Map.of("name", "Hợp đồng", "kind", "CONTRACT", "attachmentIds", List.of(p1)), 409);
        // A page forgotten is added after the others.
        String id = invoice.path("id").asText();
        JsonNode more = call(write(post(docs + "/" + id + "/pages"), bao), Map.of("attachmentIds", List.of(p3)), 200);
        assertThat(more.path("pages")).hasSize(3);
        assertThat(more.at("/pages/2/position").asInt()).isEqualTo(2);

        // Set aside while the work is open: kept for the record, out of the list.
        String wrong = call(write(post(docs), bao), Map.of("name", "Nhầm", "kind", "OTHER", "attachmentIds", List.of(p4)), 201)
                .path("id").asText();
        call(write(delete(docs + "/" + wrong), stranger), null, 404);
        call(write(delete(docs + "/" + wrong), bao), null, 200);
        assertThat(jdbc.queryForObject("select removed_at is not null from lot_documents where id=?::uuid", Boolean.class, wrong)).isTrue();
        JsonNode list = read(a, docs);
        assertThat(list).hasSize(1);
        assertThat(list.at("/0/id").asText()).isEqualTo(id);
        call(as(get(docs), stranger), null, 404);
        // Pages are kept as saved.
        assertThatThrownBy(() -> jdbc.update("update lot_document_pages set position=9 where attachment_id=?", p1))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Handed in: no new papers. Accepted: they are the new lot's.
        recordWhole(bao, task);
        call(write(post("/work-tasks/" + task + "/hand-in"), bao), null, 200);
        intent(bao, task, 409);
        call(write(post(docs), bao), Map.of("name", "Kiểm dịch", "kind", "QUARANTINE", "attachmentIds", List.of(p4)), 409);
        call(write(post("/work-tasks/" + task + "/review"), a), Map.of("decision", "ACCEPT"), 200);
        UUID lot = jdbc.queryForObject("select id from production_batches where farm_id=? and barn_id=?", UUID.class, a.farm(), barn);
        JsonNode cabinet = read(a, "/production-batches/" + lot + "/documents");
        assertThat(cabinet).hasSize(1);
        assertThat(cabinet.at("/0/lotId").asText()).isEqualTo(lot.toString());
        assertThat(cabinet.at("/0/pages")).hasSize(3);
        assertThat(cabinet.at("/0/intakeTaskId").asText()).isEqualTo(task);
        assertThat(jdbc.queryForObject("select production_batch_id from lot_documents where id=?::uuid", UUID.class, wrong)).isNull();
        // The owner keeps the cabinet: renames a paper; the worker does not.
        call(write(patch("/lot-documents/" + id), bao), Map.of("name", "Hoá đơn VAT"), 403);
        assertThat(call(write(patch("/lot-documents/" + id), a), Map.of("name", "Hoá đơn VAT"), 200).path("name").asText())
                .isEqualTo("Hoá đơn VAT");
        call(as(get("/production-batches/" + lot + "/documents"), bao), null, 403);
    }

    /** Every cow recorded with its skin set, so the intake can be handed in. */
    void recordWhole(Actor who, String task) throws Exception {
        String line = "/work-tasks/" + task + "/intake/lines/0";
        call(write(put(line + "/tag"), who), Map.of("source", "ON_COW", "code", "LD-0001"), 200);
        call(write(put(line), who), Map.of("weightKg", 252.5, "temperature", 38.5, "healthy", true), 200);
        when(vision.diagnose(any(byte[].class), eq("image/png"))).thenReturn(
                new VisionResult(VisionResult.Label.HEALTHY, 94.0, "test-model", "HEALTHY", "-", true, 8.0, "-"));
        for (String side : List.of("LEFT", "FRONT", "RIGHT", "REAR")) skin(who, line + "/photos", side);
        skin(who, line + "/scans", null);
        skin(who, line + "/scans", null);
    }

    void skin(Actor who, String path, String angle) throws Exception {
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB), "png", bytes);
        var image = new MockMultipartFile("image", "skin.png", "image/png", bytes.toByteArray());
        var r = multipart(path).file(image);
        if (angle != null) r.param("angle", angle);
        r.header("Authorization", "Bearer " + who.token()).header("X-Farm-Id", who.farm()).header("Idempotency-Key", UUID.randomUUID());
        mvc.perform(r).andExpect(status().is(201));
    }

    UUID upload(Actor who, String task) throws Exception {
        var out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(3, 4, BufferedImage.TYPE_INT_RGB), "png", out);
        byte[] bytes = out.toByteArray();
        UUID file = UUID.fromString(call(write(post("/attachments/uploads"), who), Map.of("purpose", "LOT_DOCUMENT",
                "parentId", task, "fileName", "trang.png", "declaredMediaType", "image/png", "expectedBytes", bytes.length), 201)
                .path("id").asText());
        mvc.perform(as(put("/attachments/{id}/content", file), who).contentType("image/png").content(bytes)).andExpect(status().isAccepted());
        UUID attempt = jdbc.queryForObject("SELECT id FROM attachment_upload_attempts WHERE attachment_id=?", UUID.class, file);
        assertThat(processing.process(file, attempt, jdbc.queryForObject("SELECT version FROM attachments WHERE id=?", Long.class, file))).isTrue();
        return file;
    }

    void intent(Actor who, String task, int code) throws Exception {
        call(write(post("/attachments/uploads"), who), Map.of("purpose", "LOT_DOCUMENT", "parentId", task,
                "fileName", "trang.png", "declaredMediaType", "image/png", "expectedBytes", 100), code);
    }

    void start(Actor who, String task) throws Exception {
        long version = read(who, "/work-tasks/" + task).path("version").asLong();
        call(write(post("/work-tasks/" + task + "/start"), who), Map.of("expectedVersion", version), 200);
    }

    @AfterEach
    void cleanup() { files.reset(); }

    Actor owner() throws Exception {
        String n = "ldoc_" + UUID.randomUUID().toString().replace("-", "");
        var d = call(post("/test/farms").with(r -> { r.setRemoteAddr(n); return r; }),
                Map.of("username", n, "email", n + "@example.test", "password", "StrongPass!123", "farmName", n), 201);
        Actor a = new Actor(d.path("token").asText(), UUID.fromString(d.at("/user/memberships/0/farmId").asText()),
                UUID.fromString(d.at("/user/id").asText()), UUID.fromString(d.at("/user/memberships/0/id").asText()));
        return a;
    }

    Actor worker(Actor a) throws Exception {
        Actor b = owner();
        UUID member = UUID.randomUUID();
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) values (?,?,?,'FIELD_WORKER','ACTIVE')",
                member, a.farm(), b.user());
        return new Actor(b.token(), a.farm(), b.user(), member);
    }

    MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder r, Actor a) {
        return r.header("Authorization", "Bearer " + a.token()).header("X-Farm-Id", a.farm())
                .with(http -> { http.setRemoteAddr("lot_doc_" + a.user()); return http; });
    }

    MockHttpServletRequestBuilder write(MockHttpServletRequestBuilder r, Actor a) {
        return as(r, a).header("Idempotency-Key", UUID.randomUUID());
    }

    JsonNode read(Actor a, String path) throws Exception { return call(as(get(path), a), null, 200); }

    JsonNode call(MockHttpServletRequestBuilder r, Object body, int code) throws Exception {
        if (body != null) r.contentType("application/json").content(json.writeValueAsString(body));
        return json.readTree(mvc.perform(r).andExpect(status().is(code)).andReturn().getResponse().getContentAsString()).path("data");
    }
}
