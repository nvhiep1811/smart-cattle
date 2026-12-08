package com.smartcattle.core_service.domain.operations.intake;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class LotDocumentRepository {
    private final JdbcTemplate jdbc;

    /** A document as kept, before its pages. */
    record Row(UUID id, String name, String kind, UUID taskId, UUID lotId, UUID orderId, String createdBy, Instant createdAt) { }

    record PageRow(UUID documentId, UUID attachmentId, int position, String fileName, String mediaType) { }

    record PageScope(UUID documentId, UUID taskId) { }

    private static final String ROW = """
            SELECT d.id, d.name, d.kind, d.work_task_id, d.production_batch_id, d.intake_order_id, d.created_at,
                   COALESCE(NULLIF(m.farm_display_name, ''), NULLIF(u.display_name, ''), u.username) AS created_by
            FROM lot_documents d
            JOIN users u ON u.id = d.created_by
            LEFT JOIN farm_memberships m ON m.farm_id = d.farm_id AND m.user_id = d.created_by
            """;

    private static Row row(java.sql.ResultSet r) throws java.sql.SQLException {
        return new Row(r.getObject("id", UUID.class), r.getString("name"), r.getString("kind"),
                r.getObject("work_task_id", UUID.class), r.getObject("production_batch_id", UUID.class),
                r.getObject("intake_order_id", UUID.class), r.getString("created_by"),
                r.getTimestamp("created_at").toInstant());
    }

    void insert(UUID farm, UUID id, UUID task, String name, String kind, UUID by) {
        jdbc.update("INSERT INTO lot_documents(id, farm_id, work_task_id, name, kind, created_by) VALUES (?,?,?,?,?,?)",
                id, farm, task, name, kind, by);
    }

    void insertForOwner(UUID farm, UUID id, UUID orderId, UUID taskId, UUID lotId, String name, String kind, UUID by) {
        jdbc.update("""
                INSERT INTO lot_documents(id, farm_id, work_task_id, intake_order_id, production_batch_id, name, kind, created_by)
                VALUES (?,?,?,?,?,?,?,?)
                """, id, farm, taskId, orderId, lotId, name, kind, by);
    }

    /** A document of the work still kept (not set aside). */
    Optional<Row> kept(UUID farm, UUID task, UUID id) {
        return jdbc.query(ROW + " WHERE d.farm_id = ? AND d.work_task_id = ? AND d.id = ? AND d.removed_at IS NULL",
                (r, n) -> row(r), farm, task, id).stream().findFirst();
    }

    Optional<Row> find(UUID farm, UUID id) {
        return jdbc.query(ROW + " WHERE d.farm_id = ? AND d.id = ? AND d.removed_at IS NULL", (r, n) -> row(r), farm, id)
                .stream().findFirst();
    }

    List<Row> ofTask(UUID farm, UUID task) {
        return jdbc.query(ROW + " WHERE d.farm_id = ? AND d.work_task_id = ? AND d.removed_at IS NULL ORDER BY d.created_at, d.id",
                (r, n) -> row(r), farm, task);
    }

    List<Row> ofLot(UUID farm, UUID lot) {
        return jdbc.query(ROW + " WHERE d.farm_id = ? AND d.production_batch_id = ? AND d.removed_at IS NULL ORDER BY d.created_at, d.id",
                (r, n) -> row(r), farm, lot);
    }

    int keptCount(UUID farm, UUID task) {
        return jdbc.queryForObject("SELECT count(*) FROM lot_documents WHERE farm_id = ? AND work_task_id = ? AND removed_at IS NULL",
                Integer.class, farm, task);
    }

    int keptLotCount(UUID farm, UUID lot) {
        return jdbc.queryForObject("SELECT count(*) FROM lot_documents WHERE farm_id = ? AND production_batch_id = ? AND removed_at IS NULL",
                Integer.class, farm, lot);
    }

    boolean lotExists(UUID farm, UUID lot) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM production_batches WHERE farm_id = ? AND id = ?)",
                Boolean.class, farm, lot));
    }

    List<PageRow> pages(UUID farm, List<UUID> documents) {
        if (documents.isEmpty()) return List.of();
        return jdbc.query("""
                SELECT p.document_id, p.attachment_id, p.position, a.file_name,
                       COALESCE(a.verified_media_type, a.declared_media_type) AS media_type
                FROM lot_document_pages p
                JOIN attachments a ON a.id = p.attachment_id AND a.farm_id = p.farm_id
                WHERE p.farm_id = ? AND p.document_id = ANY(?)
                ORDER BY p.position
                """,
                (r, n) -> new PageRow(r.getObject(1, UUID.class), r.getObject(2, UUID.class), r.getInt(3),
                        r.getString(4), r.getString(5)),
                farm, documents.toArray(UUID[]::new));
    }

    int pageCount(UUID farm, UUID document) {
        return jdbc.queryForObject("SELECT count(*) FROM lot_document_pages WHERE farm_id = ? AND document_id = ?", Integer.class, farm, document);
    }

    /** A set of pages to bind to a paper (the binding target). */
    void newSet(UUID farm, UUID task, UUID document, UUID set) {
        jdbc.update("INSERT INTO lot_document_page_sets(id, farm_id, work_task_id, document_id) VALUES (?,?,?,?)", set, farm, task, document);
    }

    /** The paper a set of pages is for, while the paper is kept. */
    Optional<UUID> setDocument(UUID farm, UUID task, UUID set) {
        return jdbc.query("""
                SELECT s.document_id FROM lot_document_page_sets s
                JOIN lot_documents d ON d.id = s.document_id AND d.farm_id = s.farm_id AND d.removed_at IS NULL
                WHERE s.farm_id = ? AND s.work_task_id = ? AND s.id = ?
                """, (r, n) -> r.getObject(1, UUID.class), farm, task, set).stream().findFirst();
    }

    /** The paper a draft-bound set of pages is for, while the paper is kept (work_task_id may be null or set). */
    Optional<PageScope> setDocumentForDraft(UUID farm, UUID set) {
        return jdbc.query("""
                SELECT s.document_id, s.work_task_id FROM lot_document_page_sets s
                JOIN lot_documents d ON d.id = s.document_id AND d.farm_id = s.farm_id AND d.removed_at IS NULL
                WHERE s.farm_id = ? AND s.id = ?
                """, (r, n) -> new PageScope(r.getObject(1, UUID.class), r.getObject(2, UUID.class)), farm, set)
                .stream().findFirst();
    }

    /** The set's pages, after the paper's pages so far (worker task upload). */
    void link(UUID farm, UUID task, UUID set, List<UUID> attachments) {
        UUID document = setDocument(farm, task, set).orElseThrow();
        int next = pageCount(farm, document);
        for (int i = 0; i < attachments.size(); i++)
            jdbc.update("""
                    INSERT INTO lot_document_pages(attachment_id, farm_id, purpose, work_task_id, document_id, set_id, position)
                    VALUES (?,?,'LOT_DOCUMENT',?,?,?,?)
                    """, attachments.get(i), farm, task, document, set, next + i);
    }

    /** The set's pages bound from an owner LOT_DOCUMENT_CREATE draft. */
    void linkDraft(UUID farm, UUID set, List<UUID> attachments) {
        PageScope scope = setDocumentForDraft(farm, set).orElseThrow();
        int next = pageCount(farm, scope.documentId());
        for (int i = 0; i < attachments.size(); i++)
            jdbc.update("""
                    INSERT INTO lot_document_pages(attachment_id, farm_id, purpose, work_task_id, document_id, set_id, position)
                    VALUES (?,?,'LOT_DOCUMENT_CREATE',?,?,?,?)
                    """, attachments.get(i), farm, scope.taskId(), scope.documentId(), set, next + i);
    }

    List<UUID> boundIds(UUID farm, UUID task, UUID set) {
        return jdbc.queryForList("SELECT attachment_id FROM lot_document_pages WHERE farm_id = ? AND work_task_id = ? AND set_id = ? ORDER BY position",
                UUID.class, farm, task, set);
    }

    boolean pageOfTask(UUID farm, UUID task, UUID attachment) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM lot_document_pages WHERE farm_id = ? AND work_task_id = ? AND attachment_id = ?)",
                Boolean.class, farm, task, attachment));
    }

    Optional<PageScope> pageScope(UUID farm, UUID attachment) {
        return jdbc.query("""
                SELECT p.document_id, d.work_task_id
                FROM lot_document_pages p
                JOIN lot_documents d ON d.id = p.document_id AND d.farm_id = p.farm_id
                WHERE p.farm_id = ? AND p.attachment_id = ?
                """, (r, n) -> new PageScope(r.getObject(1, UUID.class), r.getObject(2, UUID.class)), farm, attachment)
                .stream().findFirst();
    }

    boolean remove(UUID farm, UUID task, UUID id, UUID by, Instant at) {
        return jdbc.update("UPDATE lot_documents SET removed_by = ?, removed_at = ? WHERE farm_id = ? AND work_task_id = ? AND id = ? AND removed_at IS NULL",
                by, Timestamp.from(at), farm, task, id) == 1;
    }

    void rename(UUID farm, UUID id, String name, UUID by, Instant at) {
        jdbc.update("UPDATE lot_documents SET name = ?, renamed_by = ?, renamed_at = ? WHERE farm_id = ? AND id = ? AND removed_at IS NULL",
                name, by, Timestamp.from(at), farm, id);
    }

    /** The intake accepted: its papers still kept are the lot's. */
    void toLot(UUID farm, UUID task, UUID lot) {
        jdbc.update("UPDATE lot_documents SET production_batch_id = ? WHERE farm_id = ? AND work_task_id = ? AND removed_at IS NULL",
                lot, farm, task);
    }

    /** The farm of an intake work task (none when the task is not an intake). */
    Optional<UUID> intakeFarm(UUID task) {
        return jdbc.query("""
                SELECT t.farm_id FROM work_tasks t JOIN work_task_specs s ON s.farm_id = t.farm_id AND s.work_task_id = t.id
                WHERE t.id = ? AND s.task_type = 'intake'
                """, (r, n) -> r.getObject(1, UUID.class), task).stream().findFirst();
    }

    boolean owner(UUID farm, UUID user) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM farm_memberships WHERE farm_id = ? AND user_id = ? AND farm_role = 'FARM_OWNER' AND status = 'ACTIVE')",
                Boolean.class, farm, user));
    }

    /** The users doing the work (its assignee and the keepers it is shared with), its status and review state. */
    record Work(List<UUID> doers, String status, String review) { }

    Optional<Work> work(UUID farm, UUID task) {
        return jdbc.query("""
                SELECT ARRAY(SELECT m.user_id FROM farm_memberships m WHERE m.status='ACTIVE' AND m.farm_id=t.farm_id
                        AND (m.id=t.assigned_membership_id OR m.id=ANY(COALESCE(s.helper_membership_ids,'{}')))),
                    t.status, COALESCE(s.review_state,'OPEN')
                FROM work_tasks t JOIN work_task_specs s ON s.farm_id=t.farm_id AND s.work_task_id=t.id
                WHERE t.farm_id=? AND t.id=? AND s.task_type='intake'
                """, (r, n) -> new Work(List.of((UUID[]) r.getArray(1).getArray()), r.getString(2), r.getString(3)), farm, task)
                .stream().findFirst();
    }
}
