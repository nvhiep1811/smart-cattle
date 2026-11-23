package com.smartcattle.core_service.domain.operations.health;

import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.available;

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

/**
 * Who may upload, bind and read the photos of a health report. Uploading and binding: only whoever wrote the report,
 * within a day of writing it. Reading: the writer and the farm's owners. Anyone else sees nothing.
 */
@Component
@RequiredArgsConstructor
public class HealthRecordPhotoHandler implements AttachmentPurposeHandler {
    private final JdbcTemplate jdbc;

    private record RecordRow(UUID writer, boolean fresh) { }

    @Override public Purpose purpose() { return Purpose.HEALTH_RECORD_EVIDENCE; }

    @Override public UUID farm(UUID record) {
        return jdbc.query("SELECT farm_id FROM health_records WHERE id=?", (r, n) -> r.getObject(1, UUID.class), record)
                .stream().findFirst().orElseThrow(OperationsNotFoundException::new);
    }

    @Override public void authorizeParent(Caller caller, Scope scope, boolean write) {
        if (caller.channel() != AccessChannel.TENANT || !scope.farmId().equals(caller.farmId())) throw new OperationsNotFoundException();
        RecordRow row = record(scope.farmId(), scope.parentId(), write);
        boolean writer = caller.userId().equals(row.writer());
        if (write) {
            if (!writer) throw new OperationsNotFoundException();
            available(row.fresh(), "Photos are added within a day of the report");
        } else if (!writer && !owner(scope.farmId(), caller.userId())) throw new OperationsNotFoundException();
    }

    @Override public void authorizeBinding(Caller caller, BindingTarget target) {
        authorizeParent(caller, new Scope(target.farmId(), caller.userId(), purpose(), target.parentId(), null), true);
    }

    @Override public List<UUID> boundIds(BindingTarget target) {
        return jdbc.query("SELECT attachment_id FROM health_record_photo_links WHERE farm_id=? AND health_record_id=? AND photo_set_id=? ORDER BY position",
                (r, n) -> r.getObject(1, UUID.class), target.farmId(), target.parentId(), target.resourceId());
    }

    /** One bind call is one set (its id is the binding's resource); it is appended after the photos bound before. */
    @Override public void link(Caller caller, BindingTarget target, List<UUID> ids) {
        authorizeBinding(caller, target);
        int start = jdbc.queryForObject("SELECT count(*) FROM health_record_photo_links WHERE farm_id=? AND health_record_id=?",
                Integer.class, target.farmId(), target.parentId());
        for (int i = 0; i < ids.size(); i++)
            jdbc.update("INSERT INTO health_record_photo_links(attachment_id,farm_id,purpose,health_record_id,photo_set_id,position) VALUES (?,?,'HEALTH_RECORD_EVIDENCE',?,?,?)",
                    ids.get(i), target.farmId(), target.parentId(), target.resourceId(), start + i);
    }

    @Override public void authorizeBound(Caller caller, Scope scope, UUID attachment) {
        authorizeParent(caller, scope, false);
        boolean linked = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM health_record_photo_links WHERE attachment_id=? AND farm_id=? AND health_record_id=?)",
                Boolean.class, attachment, scope.farmId(), scope.parentId()));
        if (!linked) throw new OperationsNotFoundException();
    }

    private RecordRow record(UUID farm, UUID record, boolean lock) {
        return jdbc.query("SELECT created_by, created_at > now() - interval '24 hours' FROM health_records WHERE farm_id=? AND id=?"
                        + (lock ? " FOR UPDATE" : ""),
                (r, n) -> new RecordRow(r.getObject(1, UUID.class), r.getBoolean(2)), farm, record)
                .stream().findFirst().orElseThrow(OperationsNotFoundException::new);
    }

    private boolean owner(UUID farm, UUID user) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM farm_memberships WHERE farm_id=? AND user_id=? AND farm_role='FARM_OWNER' AND status='ACTIVE')",
                Boolean.class, farm, user));
    }
}
