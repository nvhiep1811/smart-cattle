package com.smartcattle.core_service.domain.support.repository;

import com.smartcattle.core_service.domain.attachment.spi.AttachmentMessageRow;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.AccessChannel;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.BindingTarget;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Caller;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.Purpose;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class SupportConversationAttachmentRepository {
    private final JdbcTemplate jdbc;

    public List<UUID> findFarm(UUID parent) {
        return jdbc.query("SELECT farm_id FROM support_conversations WHERE id=?",
                (row, number) -> row.getObject(1, UUID.class), parent);
    }

    public boolean ownsMessage(BindingTarget target, UUID sender, UUID draft) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM support_messages m JOIN support_conversations c ON c.id=m.conversation_id
                    WHERE m.id=? AND c.id=? AND c.farm_id=? AND m.sender_user_id=? AND m.command_scope=?
                        AND (?=false OR c.opened_by=m.sender_user_id))
                """, Boolean.class, target.resourceId(), target.parentId(), target.farmId(), sender,
                draft == null ? "MESSAGE" : "CREATE", draft != null));
    }

    public List<UUID> boundIds(BindingTarget target, UUID draft) {
        return jdbc.query("""
                SELECT attachment_id FROM support_conversation_attachment_links
                WHERE farm_id=? AND message_id=? AND draft_id IS NOT DISTINCT FROM ? ORDER BY position
                """, (row, index) -> row.getObject(1, UUID.class), target.farmId(), target.resourceId(), draft);
    }

    public void insertDraftConsumption(BindingTarget target, UUID sender, UUID draft) {
        jdbc.update("""
                INSERT INTO support_conversation_draft_consumptions(draft_id,farm_id,uploader_id,purpose,conversation_id)
                    VALUES (?,?,?,'SUPPORT_CONVERSATION_CREATE',?)
                """, draft, target.farmId(), sender, target.parentId());
    }

    public void insertLink(BindingTarget target, UUID sender, UUID attachment, Purpose origin, UUID draft, int position) {
        jdbc.update("""
                INSERT INTO support_conversation_attachment_links(attachment_id,farm_id,uploader_id,purpose,
                        conversation_id,message_id,message_scope,source_conversation_id,draft_id,position)
                    VALUES (?,?,?,?,?,?,?,?,?,?)
                """, attachment, target.farmId(), sender, origin.name(), target.parentId(), target.resourceId(),
                draft == null ? "MESSAGE" : "CREATE", draft == null ? target.parentId() : null, draft, position);
    }

    public List<UUID> messageIds(UUID farm, UUID attachment) {
        return jdbc.query("SELECT message_id FROM support_conversation_attachment_links WHERE attachment_id=? AND farm_id=?",
                (row, index) -> row.getObject(1, UUID.class), attachment, farm);
    }

    public List<AttachmentMessageRow> messageRows(Caller caller, List<UUID> resourceIds) {
        boolean admin = caller.channel() == AccessChannel.ADMIN;
        String acl = admin ? "" : """
                AND c.farm_id=? AND c.opened_by=? AND EXISTS(SELECT 1 FROM farm_memberships u JOIN farms f ON f.id=u.farm_id
                    WHERE u.farm_id=c.farm_id AND u.user_id=c.opened_by AND u.status='ACTIVE' AND f.status='ACTIVE')
                """;
        String placeholders = resourceIds.stream().map(ignored -> "?").collect(Collectors.joining(","));
        List<Object> parameters = new ArrayList<>(resourceIds);
        if (!admin) { parameters.add(caller.farmId()); parameters.add(caller.userId()); }
        return jdbc.query("""
                SELECT m.id AS resource_id,a.id AS attachment_id,a.file_name,a.verified_media_type,a.actual_bytes,a.state
                FROM support_messages m JOIN support_conversations c ON c.id=m.conversation_id
                LEFT JOIN support_conversation_attachment_links l ON l.message_id=m.id AND l.farm_id=c.farm_id
                LEFT JOIN attachments a ON a.id=l.attachment_id AND a.farm_id=l.farm_id
                WHERE m.id IN (%s) %s ORDER BY m.id,l.position
                """.formatted(placeholders, acl), (row, index) -> new AttachmentMessageRow(row.getObject("resource_id", UUID.class),
                        row.getObject("attachment_id", UUID.class), row.getString("file_name"),
                        row.getString("verified_media_type"), row.getLong("actual_bytes"), row.getString("state")), parameters.toArray());
    }
}
