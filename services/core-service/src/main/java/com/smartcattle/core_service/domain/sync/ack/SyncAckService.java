package com.smartcattle.core_service.domain.sync.ack;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.sync.cursor.SyncCursorRepository;
import com.smartcattle.core_service.domain.sync.cursor.SyncCursorService;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class SyncAckService {
    private final SyncCursorService cursors;
    private final SyncCursorRepository repository;
    private final SyncDeviceEventRepository events;

    @Transactional
    public SyncAckDtos.Response ack(UUID farmId, SyncAckDtos.Request request) {
        if (request == null) throw new AppException(ErrorCode.INVALID_INPUT);
        var cursor = cursors.resolve(farmId, request.deviceId(), request.cursor());
        var response = repository.acknowledge(cursor.binding(), cursor.sequence());
        SyncEventKind kind = request.trigger() != null ? request.trigger() : SyncEventKind.APP_OPEN;
        int itemsSent = request.itemsSent() != null ? request.itemsSent() : 0;
        events.record(cursor.binding(), kind, itemsSent, response.lastSyncAt());
        return response;
    }
}
