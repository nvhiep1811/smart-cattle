package com.smartcattle.core_service.integration.operations.intake;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.attachment.internal.AttachmentProcessingService;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.testsupport.attachment.AttachmentProcessingFixtures;
import com.smartcattle.core_service.testsupport.attachment.AttachmentStorageFixture;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Đợt 1b (5.6): owner attaches purchase/sale papers (image or PDF) via LOT_DOCUMENT_CREATE draft on self-intake,
 * assigned intake, or directly into a lot's cabinet (/production-batches/{lot}/documents).
 */
@SpringBootTest(properties = {
        "spring.flyway.default-schema=lot_doc_owner_verify",
        "spring.jpa.properties.hibernate.default_schema=lot_doc_owner_verify",
        "spring.datasource.hikari.schema=lot_doc_owner_verify",
        "app.attachments.enabled=true",
        "app.attachments.storage-max-bytes=4294967296",
        "app.attachments.farm-storage-max-bytes=1073741824"
})
@AutoConfigureMockMvc
@Import({AttachmentStorageFixture.StorageConfig.class, AttachmentProcessingFixtures.ProcessingConfig.class})
class LotDocumentOwnerIntegrationTest {
    private static final DateTimeFormatter LOCAL = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private static final byte[] MINIMAL_PDF = validPdfBytes();

    private static byte[] validPdfBytes() {
        try (var doc = new PDDocument(); var out = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage());
            doc.save(out);
            return out.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired AttachmentProcessingService processing;
    @Autowired OperationsClock clock;
    @Autowired AttachmentStorageFixture.FakeStorage files;
    @Autowired AttachmentProcessingFixtures.FixtureScanner scanner;
    @Autowired AttachmentProcessingFixtures.FixtureValidation validation;

    record Actor(String token, UUID farm, UUID user, UUID member) { }

    @BeforeEach
    void reset() {
        files.reset();
        scanner.reset();
        validation.unavailable = false;
    }

    @Test
    void selfIntakeAttachesImageAndPdfPapersDirectlyToNewLotAndOrder() throws Exception {
        Actor owner = owner();
        Actor otherFarmOwner = owner();
        UUID barn = createBarn(owner.farm(), "Chuồng Giấy 1", 10);

        UUID draft = createDraft(owner);
        UUID pngId = uploadDraftFile(owner, draft, "giay-mua.png", "image/png", pngBytes());
        UUID pdfId = uploadDraftFile(owner, draft, "hoa-don.pdf", "application/pdf", MINIMAL_PDF);

        Map<String, Object> body = new HashMap<>();
        body.put("breed", "Brahman lai");
        body.put("ageMonths", 16);
        body.put("sex", "MALE");
        body.put("pricePerHead", 12500000);
        body.put("barnId", barn);
        body.put("cows", List.of(Map.of("tagSource", "ON_COW", "earTagCode", "DOC-1B-01", "weightKg", 410)));
        body.put("documentDraftId", draft);
        body.put("documents", List.of(
                Map.of("name", "Giấy mua bò", "kind", "INVOICE", "attachmentIds", List.of(pngId, pdfId))
        ));

        JsonNode res = call(write(post("/intake-orders/self"), owner), body, 201);
        String lotId = res.path("lotId").asText();
        String orderId = res.path("orderId").asText();

        JsonNode docs = read(owner, "/production-batches/" + lotId + "/documents");
        assertThat(docs).hasSize(1);
        assertThat(docs.at("/0/name").asText()).isEqualTo("Giấy mua bò");
        assertThat(docs.at("/0/kind").asText()).isEqualTo("INVOICE");
        assertThat(docs.at("/0/intakeTaskId").isNull()).isTrue();
        assertThat(docs.at("/0/intakeOrderId").asText()).isEqualTo(orderId);
        assertThat(docs.at("/0/lotId").asText()).isEqualTo(lotId);
        assertThat(docs.at("/0/pages")).hasSize(2);
        assertThat(docs.at("/0/pages/1/mediaType").asText()).isEqualTo("application/pdf");
        assertThat(docs.at("/0/pages/1/fileName").asText()).isEqualTo("hoa-don.pdf");

        // Owner downloads bound PDF content; foreign farm gets 404.
        String rawPdfPath = docs.at("/0/pages/1/downloadPath").asText();
        String pdfPath = rawPdfPath.startsWith("/api/v1") ? rawPdfPath.substring("/api/v1".length()) : rawPdfPath;
        byte[] downloaded = mvc.perform(as(get(pdfPath), owner))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(downloaded).isEqualTo(MINIMAL_PDF);
        mvc.perform(as(get(pdfPath), otherFarmOwner)).andExpect(status().isForbidden());
    }

    @Test
    void assignedIntakeCanIncludeOwnerPapersVisibleInTaskReview() throws Exception {
        Actor owner = owner();
        Actor worker = worker(owner);
        UUID barn = createBarn(owner.farm(), "Chuồng Giấy 2", 10);

        UUID draft = createDraft(owner);
        UUID pdfId = uploadDraftFile(owner, draft, "hop-dong-mua.pdf", "application/pdf", MINIMAL_PDF);

        String at = clock.now().withNano(0).format(LOCAL);
        String until = clock.now().plusHours(2).withNano(0).format(LOCAL);
        Map<String, Object> body = new HashMap<>();
        body.put("breed", "Charolais");
        body.put("ageMonths", 14);
        body.put("ownTagsUnknown", 1);
        body.put("barnId", barn);
        body.put("pricePerHead", 15000000);
        body.put("scheduledAt", at);
        body.put("busyUntil", until);
        body.put("assignedMembershipId", worker.member());
        body.put("documentDraftId", draft);
        body.put("documents", List.of(
                Map.of("name", "Hợp đồng mua", "kind", "CONTRACT", "attachmentIds", List.of(pdfId))
        ));

        JsonNode order = call(write(post("/intake-orders"), owner), body, 201);
        String taskId = order.path("workTaskId").asText();

        JsonNode taskDocs = read(owner, "/work-tasks/" + taskId + "/intake/documents");
        assertThat(taskDocs).hasSize(1);
        assertThat(taskDocs.at("/0/name").asText()).isEqualTo("Hợp đồng mua");
        assertThat(taskDocs.at("/0/pages")).hasSize(1);
        assertThat(taskDocs.at("/0/pages/0/mediaType").asText()).isEqualTo("application/pdf");

        // Worker assigned to the task can also read the paper.
        JsonNode workerDocs = read(worker, "/work-tasks/" + taskId + "/intake/documents");
        assertThat(workerDocs).hasSize(1);
    }

    @Test
    void ownerAddsSaleOrAdditionalPapersDirectlyToLotWhileWorkerIsForbidden() throws Exception {
        Actor owner = owner();
        Actor worker = worker(owner);
        Actor stranger = owner();
        UUID barn = createBarn(owner.farm(), "Chuồng Giấy 3", 10);

        Map<String, Object> selfBody = Map.of(
                "breed", "Angus",
                "ageMonths", 18,
                "sex", "MALE",
                "pricePerHead", 14000000,
                "barnId", barn,
                "cows", List.of(Map.of("tagSource", "ON_COW", "earTagCode", "DOC-LOT-01", "weightKg", 430))
        );
        String lotId = call(write(post("/intake-orders/self"), owner), selfBody, 201).path("lotId").asText();

        UUID draft = createDraft(owner);
        UUID pdfId = uploadDraftFile(owner, draft, "giay-ban.pdf", "application/pdf", MINIMAL_PDF);
        Map<String, Object> addReq = Map.of(
                "draftId", draft,
                "name", "Giấy bán bò",
                "kind", "INVOICE",
                "attachmentIds", List.of(pdfId)
        );

        // Worker cannot add directly to lot cabinet (403); stranger farm gets 404.
        call(write(post("/production-batches/" + lotId + "/documents"), worker), addReq, 403);
        call(write(post("/production-batches/" + lotId + "/documents"), stranger), addReq, 404);

        JsonNode added = call(write(post("/production-batches/" + lotId + "/documents"), owner), addReq, 201);
        assertThat(added.path("lotId").asText()).isEqualTo(lotId);
        assertThat(added.path("name").asText()).isEqualTo("Giấy bán bò");
        assertThat(added.at("/pages/0/mediaType").asText()).isEqualTo("application/pdf");

        JsonNode list = read(owner, "/production-batches/" + lotId + "/documents");
        assertThat(list).hasSize(1);
    }

    private UUID createBarn(UUID farm, String name, int capacity) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO barns(id, farm_id, name, capacity, status) VALUES (?, ?, ?, ?, 'ACTIVE')",
                id, farm, name, capacity);
        return id;
    }

    private UUID createDraft(Actor who) throws Exception {
        return UUID.fromString(call(write(post("/attachment-drafts"), who),
                Map.of("purpose", "LOT_DOCUMENT_CREATE"), 201).path("id").asText());
    }

    private UUID uploadDraftFile(Actor who, UUID draft, String fileName, String mediaType, byte[] bytes) throws Exception {
        UUID id = UUID.fromString(call(write(post("/attachments/uploads"), who), Map.of(
                "purpose", "LOT_DOCUMENT_CREATE",
                "draftId", draft,
                "fileName", fileName,
                "declaredMediaType", mediaType,
                "expectedBytes", bytes.length
        ), 201).path("id").asText());
        mvc.perform(as(put("/attachments/{id}/content", id), who).contentType(mediaType).content(bytes))
                .andExpect(status().isAccepted());
        UUID attempt = jdbc.queryForObject("SELECT id FROM attachment_upload_attempts WHERE attachment_id=?", UUID.class, id);
        long version = jdbc.queryForObject("SELECT version FROM attachments WHERE id=?", Long.class, id);
        assertThat(processing.process(id, attempt, version)).isTrue();
        return id;
    }

    private byte[] pngBytes() throws Exception {
        var out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB), "png", out);
        return out.toByteArray();
    }

    private Actor owner() throws Exception {
        String key = "doco_" + UUID.randomUUID().toString().replace("-", "");
        var d = call(post("/test/farms").with(r -> { r.setRemoteAddr(key); return r; }),
                Map.of("username", key, "email", key + "@example.test", "password", "StrongPass!123", "farmName", key), 201);
        return new Actor(d.path("token").asText(), UUID.fromString(d.at("/user/memberships/0/farmId").asText()),
                UUID.fromString(d.at("/user/id").asText()), UUID.fromString(d.at("/user/memberships/0/id").asText()));
    }

    private Actor worker(Actor owner) throws Exception {
        Actor b = owner();
        UUID member = UUID.randomUUID();
        jdbc.update("INSERT INTO farm_memberships(id, farm_id, user_id, farm_role, status) VALUES (?, ?, ?, 'FIELD_WORKER', 'ACTIVE')",
                member, owner.farm(), b.user());
        return new Actor(b.token(), owner.farm(), b.user(), member);
    }

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder req, Actor who) {
        return req.header("Authorization", "Bearer " + who.token()).header("X-Farm-Id", who.farm())
                .with(http -> { http.setRemoteAddr("doc_owner_" + who.user()); return http; });
    }

    private MockHttpServletRequestBuilder write(MockHttpServletRequestBuilder req, Actor who) {
        return as(req, who).header("Idempotency-Key", UUID.randomUUID());
    }

    private JsonNode read(Actor who, String path) throws Exception {
        return call(as(get(path), who), null, 200);
    }

    private JsonNode call(MockHttpServletRequestBuilder req, Object body, int expected) throws Exception {
        if (body != null) req.contentType("application/json").content(json.writeValueAsBytes(body));
        var res = mvc.perform(req).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
        return json.readTree(res).path("data");
    }
}
