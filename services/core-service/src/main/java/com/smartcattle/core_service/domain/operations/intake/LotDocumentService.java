package com.smartcattle.core_service.domain.operations.intake;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.attachment.api.AttachmentBindings;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.AccessChannel;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.BindingTarget;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Scope;
import com.smartcattle.core_service.domain.attachment.api.AttachmentLinks;
import com.smartcattle.core_service.domain.operations.intake.LotDocumentDtos.CreateRequest;
import com.smartcattle.core_service.domain.operations.intake.LotDocumentDtos.Document;
import com.smartcattle.core_service.domain.operations.intake.LotDocumentDtos.DraftPaper;
import com.smartcattle.core_service.domain.operations.intake.LotDocumentDtos.LotCreateRequest;
import com.smartcattle.core_service.domain.operations.intake.LotDocumentDtos.Page;
import com.smartcattle.core_service.domain.operations.intake.LotDocumentDtos.PagesRequest;
import com.smartcattle.core_service.domain.operations.intake.LotDocumentDtos.RenameRequest;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Tủ hồ sơ của lô (Phase 3 + Đợt 1b): purchase/sale papers attached during worker intake, owner self-intake,
 * assigned intake creation, or directly into a lot's cabinet (/production-batches/{lot}/documents).
 */
@Service
@RequiredArgsConstructor
public class LotDocumentService {
    /** Pages a document holds; documents an intake or lot holds per batch. */
    static final int PAGES = 20, DOCUMENTS = 20;
    /** Files the attachment module binds at a time for task-scoped photos. */
    private static final int SET = 5;

    private final FarmCommandGuard guard;
    private final LotDocumentRepository repo;
    private final LotDocumentHandler access;
    private final AttachmentBindings bindings;

    @Transactional
    public Document create(UUID farm, UUID task, String key, CreateRequest r) {
        return guard.execute(farm, false, "POST", "/work-tasks/" + task + "/intake/documents", key, r, Document.class, () -> {
            UUID actor = guard.lock(farm, false);
            Caller caller = caller(farm, actor);
            access.authorizeParent(caller, scope(farm, actor, task), true);
            String name = name(r.name());
            if (repo.keptCount(farm, task) >= DOCUMENTS) throw new AppException(ErrorCode.CONFLICT, "An intake keeps " + DOCUMENTS + " papers at most");
            UUID id = UUID.randomUUID();
            repo.insert(farm, id, task, name, r.kind(), actor);
            bind(caller, farm, task, id, r.attachmentIds());
            return view(caller, repo.kept(farm, task, id).orElseThrow());
        });
    }

    /** Owner: attach a purchase/sale paper (images or PDF) directly into an existing lot's cabinet. */
    @Transactional
    public Document createForLot(UUID farm, UUID lot, String key, LotCreateRequest r) {
        return guard.execute(farm, true, "POST", "/production-batches/" + lot + "/documents", key, r, Document.class, () -> {
            UUID actor = guard.lock(farm, true);
            if (!repo.lotExists(farm, lot)) throw notFound();
            if (repo.keptLotCount(farm, lot) >= DOCUMENTS * 2) {
                throw new AppException(ErrorCode.CONFLICT, "A lot keeps " + (DOCUMENTS * 2) + " papers at most");
            }
            var paper = new DraftPaper(r.name(), r.kind(), r.attachmentIds());
            List<UUID> ids = attachFromDraft(farm, actor, null, null, lot, r.draftId(), List.of(paper));
            return view(caller(farm, actor), repo.find(farm, ids.getFirst()).orElseThrow());
        });
    }

    /**
     * Owner attaching 1..20 papers uploaded to a LOT_DOCUMENT_CREATE draft inside an intake or lot transaction.
     * Consumes the draft once all papers are bound so it cannot be replayed.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    List<UUID> attachFromDraft(UUID farm, UUID actor, UUID orderId, UUID taskId, UUID lotId,
            UUID draftId, List<DraftPaper> papers) {
        if (papers == null || papers.isEmpty()) return List.of();
        if (draftId == null) throw new AppException(ErrorCode.INVALID_INPUT, "documentDraftId is required when documents are attached");
        if (papers.size() > DOCUMENTS) throw new AppException(ErrorCode.INVALID_INPUT, "An intake keeps " + DOCUMENTS + " papers at most");
        var seen = new HashSet<UUID>();
        for (DraftPaper p : papers) {
            name(p.name());
            if (p.attachmentIds() == null || p.attachmentIds().isEmpty() || p.attachmentIds().size() > PAGES) {
                throw new AppException(ErrorCode.INVALID_INPUT, "A paper has 1 to " + PAGES + " pages");
            }
            for (UUID aid : p.attachmentIds()) {
                if (!seen.add(aid)) throw new AppException(ErrorCode.INVALID_INPUT, "A page is kept once");
            }
        }
        Caller caller = caller(farm, actor);
        var created = new java.util.ArrayList<UUID>(papers.size());
        for (DraftPaper p : papers) {
            UUID docId = UUID.randomUUID();
            repo.insertForOwner(farm, docId, orderId, taskId, lotId, name(p.name()), p.kind(), actor);
            UUID setId = UUID.randomUUID();
            repo.newSet(farm, taskId, docId, setId);
            bindings.bindDraft(caller, new BindingTarget(farm, Purpose.LOT_DOCUMENT, null, setId), draftId, p.attachmentIds());
            created.add(docId);
        }
        bindings.consumeDraft(caller, Purpose.LOT_DOCUMENT_CREATE, draftId);
        return List.copyOf(created);
    }

    @Transactional
    public Document addPages(UUID farm, UUID task, UUID id, String key, PagesRequest r) {
        return guard.execute(farm, false, "POST", "/work-tasks/" + task + "/intake/documents/" + id + "/pages", key, r, Document.class, () -> {
            UUID actor = guard.lock(farm, false);
            Caller caller = caller(farm, actor);
            access.authorizeParent(caller, scope(farm, actor, task), true);
            repo.kept(farm, task, id).orElseThrow(LotDocumentService::notFound);
            if (repo.pageCount(farm, id) + r.attachmentIds().size() > PAGES)
                throw new AppException(ErrorCode.INVALID_INPUT, "A paper has " + PAGES + " pages at most");
            bind(caller, farm, task, id, r.attachmentIds());
            return view(caller, repo.kept(farm, task, id).orElseThrow());
        });
    }

    /** Set aside while the work is open: kept for the record, out of the intake's papers and never the lot's. */
    @Transactional
    public List<Document> remove(UUID farm, UUID task, UUID id) {
        UUID actor = guard.lock(farm, false);
        Caller caller = caller(farm, actor);
        access.authorizeParent(caller, scope(farm, actor, task), true);
        if (!repo.remove(farm, task, id, actor, Instant.now())) throw notFound();
        return views(caller, repo.ofTask(farm, task));
    }

    /** The intake's papers: for the people doing it and the owners. */
    @Transactional(readOnly = true)
    public List<Document> ofIntake(UUID farm, UUID task) {
        UUID actor = guard.authorize(farm, false);
        Caller caller = caller(farm, actor);
        access.authorizeParent(caller, scope(farm, actor, task), false);
        return views(caller, repo.ofTask(farm, task));
    }

    /** Owner: the lot's papers (tủ hồ sơ). */
    @Transactional(readOnly = true)
    public List<Document> ofLot(UUID farm, UUID lot) {
        UUID actor = guard.authorize(farm, true);
        return views(caller(farm, actor), repo.ofLot(farm, lot));
    }

    /** Owner: a paper renamed, saying who and when. */
    @Transactional
    public Document rename(UUID farm, UUID id, String key, RenameRequest r) {
        return guard.execute(farm, true, "PATCH", "/lot-documents/" + id, key, r, Document.class, () -> {
            UUID actor = guard.lock(farm, true);
            repo.find(farm, id).orElseThrow(LotDocumentService::notFound);
            repo.rename(farm, id, name(r.name()), actor, Instant.now());
            return view(caller(farm, actor), repo.find(farm, id).orElseThrow());
        });
    }

    /** The pages in order, in sets of five (the attachment module binds a target once, five files a time). */
    private void bind(Caller caller, UUID farm, UUID task, UUID id, List<UUID> pages) {
        if (new HashSet<>(pages).size() != pages.size()) throw new AppException(ErrorCode.INVALID_INPUT, "A page is kept once");
        for (int from = 0; from < pages.size(); from += SET) {
            UUID set = UUID.randomUUID();
            repo.newSet(farm, task, id, set);
            bindings.bind(caller, new BindingTarget(farm, Purpose.LOT_DOCUMENT, task, set), pages.subList(from, Math.min(from + SET, pages.size())));
        }
    }

    private List<Document> views(Caller caller, List<LotDocumentRepository.Row> rows) {
        var pages = repo.pages(caller.farmId(), rows.stream().map(LotDocumentRepository.Row::id).toList()).stream()
                .collect(Collectors.groupingBy(LotDocumentRepository.PageRow::documentId));
        return rows.stream().map(d -> new Document(d.id(), d.name(), d.kind(), d.taskId(), d.lotId(), d.createdBy(), d.createdAt(),
                pages.getOrDefault(d.id(), List.of()).stream()
                        .map(p -> new Page(p.attachmentId(), p.position(), AttachmentLinks.path(caller, p.attachmentId()) + "/content",
                                p.fileName(), p.mediaType()))
                        .toList(),
                d.orderId())).toList();
    }

    private Document view(Caller caller, LotDocumentRepository.Row row) {
        return views(caller, List.of(row)).getFirst();
    }

    private static String name(String raw) {
        String name = raw == null ? "" : raw.strip();
        if (name.isEmpty()) throw new AppException(ErrorCode.INVALID_INPUT, "Name the paper");
        return name;
    }

    private static Caller caller(UUID farm, UUID actor) { return new Caller(actor, farm, AccessChannel.TENANT); }

    private static Scope scope(UUID farm, UUID actor, UUID task) { return new Scope(farm, actor, Purpose.LOT_DOCUMENT, task, null); }

    private static AppException notFound() { return new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found in selected farm"); }
}
