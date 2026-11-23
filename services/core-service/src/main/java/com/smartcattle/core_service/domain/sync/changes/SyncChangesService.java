package com.smartcattle.core_service.domain.sync.changes;

import com.smartcattle.core_service.domain.sync.cursor.SyncCursorRepository;
import com.smartcattle.core_service.domain.sync.cursor.SyncCursorService;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.sync.journal.SyncChange.EntityType;
import com.smartcattle.core_service.domain.sync.journal.SyncChange.Operation;
import com.smartcattle.core_service.domain.sync.changes.SyncChangesDtos.Item;
import com.smartcattle.core_service.domain.sync.changes.SyncChangesDtos.Page;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class SyncChangesService {
    private final SyncCursorService cursors;
    private final SyncCursorRepository positions;
    private final SyncChangesRepository changes;

    @Transactional(isolation = Isolation.READ_COMMITTED, timeout = 30)
    public Page page(UUID farm, UUID device, String token, int limit) {
        if (limit < 1 || limit > 200) throw new AppException(ErrorCode.INVALID_INPUT);
        var resolved = cursors.resolve(farm, device, token);
        long upper = positions.position(farm).watermark();
        var rows = changes.scan(resolved.binding(), resolved.sequence(), upper, limit);
        if (rows.size() != Math.min((long) limit, upper - resolved.sequence())) {
            throw new AppException(ErrorCode.SYNC_BOOTSTRAP_REQUIRED);
        }
        long scanned = resolved.sequence();
        List<Item> visible = new ArrayList<>();
        for (var row : rows) {
            Item item = row.item();
            if (item.sequence() != ++scanned) throw new AppException(ErrorCode.SYNC_BOOTSTRAP_REQUIRED);
            // Current producers only delete cattle and barns, which every member sees (visibility ELSE true).
            // Do not guess visibility for future delete producers.
            if (item.operation() == Operation.DELETE
                    && item.entityType() != EntityType.CATTLE && item.entityType() != EntityType.BARN) {
                throw new AppException(ErrorCode.SYNC_BOOTSTRAP_REQUIRED);
            }
            if (row.visible()) visible.add(item);
        }
        // Revalidate the original scope before issuing a cursor for the delivered data.
        cursors.resolve(farm, device, token);
        String next = cursors.issue(farm, device, scanned).cursor();
        return new Page(List.copyOf(visible), next, scanned < upper);
    }
}
