package com.smartcattle.core_service.domain.operations.acceptance;

import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.AccessChannel;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.BindingTarget;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Scope;
import com.smartcattle.core_service.domain.attachment.spi.AttachmentPurposeHandler;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.available;

/**
 * Who may upload, bind and read the photos of a work task's steps. Uploading and binding: only the assignee, only
 * while the task is open and not handed in. Reading: the assignee and the farm's owners. Anyone else sees nothing.
 */
@Component
@RequiredArgsConstructor
public class WorkTaskPhotoHandler implements AttachmentPurposeHandler {
    private final JdbcTemplate jdbc;

    /** The users who do the task: its assignee and the keepers it is shared with. */
    private record TaskRow(List<UUID> doers, String status, String review) { }

    @Override public Purpose purpose() { return Purpose.WORK_TASK_EVIDENCE; }

    @Override public UUID farm(UUID task) {
        return jdbc.query("SELECT farm_id FROM work_tasks WHERE id=?", (r, n) -> r.getObject(1, UUID.class), task)
                .stream().findFirst().orElseThrow(OperationsNotFoundException::new);
    }

    @Override public void authorizeParent(Caller caller, Scope scope, boolean write) {
        if (caller.channel() != AccessChannel.TENANT || !scope.farmId().equals(caller.farmId())) throw new OperationsNotFoundException();
        TaskRow task = task(scope.farmId(), scope.parentId(), write);
        boolean assignee = task.doers().contains(caller.userId());
        if (write) {
            if (!assignee) throw new OperationsNotFoundException();
            available((task.status().equals("PLANNED") || task.status().equals("IN_PROGRESS"))
                    && !task.review().equals("SUBMITTED") && !task.review().equals("ACCEPTED"), "The task does not take new photos");
        } else if (!assignee && !owner(scope.farmId(), caller.userId())) throw new OperationsNotFoundException();
    }

    @Override public void authorizeBinding(Caller caller, BindingTarget target) {
        boolean own = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM work_task_evidence_files WHERE farm_id=? AND work_task_id=? AND id=? AND uploader_id=?)",
                Boolean.class, target.farmId(), target.parentId(), target.resourceId(), caller.userId()));
        if (!own) throw new OperationsNotFoundException();
    }

    @Override public List<UUID> boundIds(BindingTarget target) {
        return jdbc.query("SELECT attachment_id FROM work_task_evidence_file_links WHERE farm_id=? AND work_task_id=? AND evidence_file_id=? ORDER BY position",
                (r, n) -> r.getObject(1, UUID.class), target.farmId(), target.parentId(), target.resourceId());
    }

    @Override public void link(Caller caller, BindingTarget target, List<UUID> ids) {
        authorizeBinding(caller, target);
        for (int position = 0; position < ids.size(); position++)
            jdbc.update("INSERT INTO work_task_evidence_file_links(attachment_id,farm_id,purpose,work_task_id,evidence_file_id,position) VALUES (?,?,'WORK_TASK_EVIDENCE',?,?,?)",
                    ids.get(position), target.farmId(), target.parentId(), target.resourceId(), position);
    }

    @Override public void authorizeBound(Caller caller, Scope scope, UUID attachment) {
        authorizeParent(caller, scope, false);
        boolean linked = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM work_task_evidence_file_links WHERE attachment_id=? AND farm_id=? AND work_task_id=?)",
                Boolean.class, attachment, scope.farmId(), scope.parentId()));
        if (!linked) throw new OperationsNotFoundException();
    }

    private TaskRow task(UUID farm, UUID task, boolean lock) {
        return jdbc.query("""
                SELECT ARRAY(SELECT m.user_id FROM farm_memberships m WHERE m.status='ACTIVE' AND m.farm_id=t.farm_id
                        AND (m.id=t.assigned_membership_id OR m.id=ANY(COALESCE(s.helper_membership_ids,'{}')))),
                    t.status, COALESCE(s.review_state,'OPEN')
                FROM work_tasks t
                LEFT JOIN work_task_specs s ON s.farm_id=t.farm_id AND s.work_task_id=t.id
                WHERE t.farm_id=? AND t.id=?
                """ + (lock ? " FOR UPDATE OF t" : ""), (r, n) -> new TaskRow(List.of((UUID[]) r.getArray(1).getArray()), r.getString(2), r.getString(3)), farm, task)
                .stream().findFirst().orElseThrow(OperationsNotFoundException::new);
    }

    private boolean owner(UUID farm, UUID user) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM farm_memberships WHERE farm_id=? AND user_id=? AND farm_role='FARM_OWNER' AND status='ACTIVE')",
                Boolean.class, farm, user));
    }
}
