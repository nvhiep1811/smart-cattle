package com.smartcattle.core_service.domain.sync.ack;

import com.smartcattle.core_service.domain.sync.cursor.SyncCursorRepository;
import com.smartcattle.core_service.domain.sync.cursor.SyncCursorService;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class SyncAckService {
    private final SyncCursorService cursors;
    private final SyncCursorRepository repository;

    @Transactional
    public SyncAckDtos.Response ack(UUID farmId, SyncAckDtos.Request request) {
        if (request == null) throw new AppException(ErrorCode.INVALID_INPUT);
        var cursor = cursors.resolve(farmId, request.deviceId(), request.cursor());
        return repository.acknowledge(cursor.binding(), cursor.sequence());
    }
}
