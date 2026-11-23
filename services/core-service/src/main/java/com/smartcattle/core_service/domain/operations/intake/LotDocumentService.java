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
import org.springframework.transaction.annotation.Transactional;

/**
 * Tủ hồ sơ của lô (Phase 3). The people doing an intake keep its purchase papers as documents: each named, of a kind,
 * its pages photographed and scanned (LOT_DOCUMENT uploads for the intake), bound in order when it is saved and kept as
 * saved; a page forgotten goes after the others; a document is never deleted, only set aside while the work is open.
 * Accepting the intake makes its papers the lot's (IntakeAcceptance); the owner reads the lot's papers and renames them.
 */
@Service
@RequiredArgsConstructor
public class LotDocumentService {
    /** Pages a document holds; documents an intake holds. */
    static final int PAGES = 20, DOCUMENTS = 20;
    /** Files the attachment module binds at a time. */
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
                        .map(p -> new Page(p.attachmentId(), p.position(), AttachmentLinks.path(caller, p.attachmentId()) + "/content"))
                        .toList())).toList();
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
