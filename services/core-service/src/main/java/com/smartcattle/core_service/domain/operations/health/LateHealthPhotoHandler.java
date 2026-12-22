package com.smartcattle.core_service.domain.operations.health;

import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.*;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.FileSummary;
import com.smartcattle.core_service.domain.attachment.api.AttachmentLinks;
import com.smartcattle.core_service.domain.attachment.spi.AttachmentPurposeHandler;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.available;

@Component
@RequiredArgsConstructor
class LateHealthPhotoHandler implements AttachmentPurposeHandler {
    private final JdbcTemplate jdbc;

    @Override public Purpose purpose() { return Purpose.LATE_HEALTH_EVIDENCE; }

    @Override public UUID farm(UUID id) {
        return jdbc.query("SELECT farm_id FROM late_health_reports WHERE id=?", (r,n) -> r.getObject(1, UUID.class), id)
                .stream().findFirst().orElseThrow(OperationsNotFoundException::new);
    }

    @Override public void authorizeParent(Caller caller, Scope scope, boolean write) {
        if (caller.channel() != AccessChannel.TENANT || !scope.farmId().equals(caller.farmId()))
            throw new OperationsNotFoundException();
        boolean fresh = jdbc.query("""
                SELECT h.received_at > now() - interval '24 hours'
                FROM late_health_reports h JOIN farm_memberships m ON m.farm_id=h.farm_id
                WHERE h.farm_id=? AND h.id=? AND m.user_id=? AND m.status='ACTIVE'
                  AND (m.user_id=h.reporter_id OR (? AND m.farm_role='FARM_OWNER'))
                """ + (write ? " FOR UPDATE OF h" : ""), (r,n) -> r.getBoolean(1),
                scope.farmId(), scope.parentId(), caller.userId(), !write)
                .stream().findFirst().orElseThrow(OperationsNotFoundException::new);
        if (write) available(fresh, "Photos are added within a day of receipt");
    }

    @Override public void authorizeBinding(Caller caller, BindingTarget target) {
        authorizeParent(caller, new Scope(target.farmId(), caller.userId(), purpose(), target.parentId(), null), true);
    }

    @Override public List<UUID> boundIds(BindingTarget target) {
        return jdbc.query("""
                SELECT attachment_id FROM late_health_photo_links
                WHERE farm_id=? AND late_report_id=? AND photo_set_id=? ORDER BY position
                """, (r,n) -> r.getObject(1, UUID.class), target.farmId(), target.parentId(), target.resourceId());
    }

    @Override public void link(Caller caller, BindingTarget target, List<UUID> ids) {
        authorizeBinding(caller, target);
        int start = jdbc.queryForObject("SELECT count(*) FROM late_health_photo_links WHERE farm_id=? AND late_report_id=?",
                Integer.class, target.farmId(), target.parentId());
        available(start + ids.size() <= 10, "At most ten photos per report");
        for (int i = 0; i < ids.size(); i++)
            jdbc.update("""
                    INSERT INTO late_health_photo_links(attachment_id,farm_id,purpose,late_report_id,photo_set_id,position)
                    VALUES (?,?,'LATE_HEALTH_EVIDENCE',?,?,?)
                    """, ids.get(i), target.farmId(), target.parentId(), target.resourceId(), start + i);
    }

    @Override public void authorizeBound(Caller caller, Scope scope, UUID attachment) {
        authorizeParent(caller, scope, false);
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM late_health_photo_links WHERE farm_id=? AND late_report_id=? AND attachment_id=?)
                """, Boolean.class, scope.farmId(), scope.parentId(), attachment))) throw new OperationsNotFoundException();
    }

    List<FileSummary> list(Caller caller, UUID report) {
        authorizeParent(caller, new Scope(caller.farmId(), caller.userId(), purpose(), report, null), false);
        return jdbc.query("""
                SELECT a.id,a.file_name,a.verified_media_type,a.actual_bytes FROM late_health_photo_links l
                JOIN attachments a ON a.id=l.attachment_id AND a.farm_id=l.farm_id
                WHERE l.farm_id=? AND l.late_report_id=? AND a.state='BOUND' ORDER BY l.position
                """, (r,n) -> {
            UUID id = r.getObject(1, UUID.class);
            return new FileSummary(id, r.getString(2), r.getString(3), r.getLong(4), State.BOUND,
                    AttachmentLinks.path(caller, id) + "/content");
        }, caller.farmId(), report);
    }
}
