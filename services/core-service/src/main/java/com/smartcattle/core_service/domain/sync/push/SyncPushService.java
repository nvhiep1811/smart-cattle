package com.smartcattle.core_service.domain.sync.push;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.GrowthRequest;
import com.smartcattle.core_service.domain.cattle.exception.CattleNotFoundException;
import com.smartcattle.core_service.domain.operations.care.CareDtos;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos;
import com.smartcattle.core_service.domain.operations.work.WorkTaskRequestDecoder;
import com.smartcattle.core_service.domain.sync.push.SyncPushDtos.Operation;
import com.smartcattle.core_service.domain.sync.push.SyncPushDtos.Prepared;
import com.smartcattle.core_service.domain.sync.push.SyncPushDtos.Request;
import com.smartcattle.core_service.domain.sync.push.SyncPushDtos.Response;
import com.smartcattle.core_service.domain.sync.push.SyncPushDtos.Result;
import com.smartcattle.core_service.domain.sync.push.SyncPushDtos.Type;
import jakarta.validation.Validator;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

@Service
@RequiredArgsConstructor
public class SyncPushService {
    private final SyncPushWorker worker;
    private final Validator validator;
    private final WorkTaskRequestDecoder workTaskDecoder;
    private final JsonMapper mapper = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();

    public Response push(UUID farm, byte[] body) {
        Request request;
        try { request = mapper.readValue(body, Request.class); }
        catch (RuntimeException ex) { throw new AppException(ErrorCode.INVALID_INPUT); }
        if (request == null || request.deviceId() == null || request.operations() == null
                || request.operations().isEmpty() || request.operations().size() > 50) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        worker.check(farm, request.deviceId());
        var ids = new HashSet<UUID>();
        var commands = new ArrayList<Prepared>();
        for (Operation operation : request.operations()) {
            if (operation == null || operation.operationId() == null || !ids.add(operation.operationId())
                    || operation.type() == null || operation.payload() == null || !operation.payload().isObject()
                    || requiresEntityId(operation.type()) != (operation.entityId() != null)) {
                throw new AppException(ErrorCode.INVALID_INPUT);
            }
            commands.add(prepare(operation));
        }
        var results = new ArrayList<Result>();
        for (Prepared command : commands) {
            try { results.add(worker.apply(farm, request.deviceId(), command)); }
            catch (AppException ex) {
                var error = ex.getErrorCode();
                results.add(new Result(command.operationId(), error == ErrorCode.CONFLICT ? "CONFLICT" : "REJECTED",
                        null, error.getCode(), error.getDefaultMessage()));
            } catch (CattleNotFoundException | OperationsNotFoundException ex) {
                results.add(new Result(command.operationId(), "REJECTED", null, "RESOURCE_NOT_FOUND", "Resource unavailable in this farm"));
            } catch (DataIntegrityViolationException ex) {
                results.add(new Result(command.operationId(), "CONFLICT", null, "CONFLICT", "Data conflicts with current state"));
            } catch (TransientDataAccessException | TransactionException ex) {
                results.add(new Result(command.operationId(), "RETRYABLE", null, "SERVICE_UNAVAILABLE", "Retry the same operation ID"));
            }
        }
        return new Response(results);
    }

    private Prepared prepare(Operation operation) {
        Object payload;
        try {
            if (operation.type() == Type.WORK_TASK_START) payload = workTaskDecoder.start(operation.payload());
            else if (operation.type() == Type.WORK_TASK_PROGRESS) payload = workTaskDecoder.progress(operation.payload());
            else if (operation.type() == Type.WORK_TASK_COMPLETE) payload = workTaskDecoder.complete(operation.payload());
            else {
            Class<?> type = switch (operation.type()) {
                case GROWTH_RECORD_CREATE -> GrowthRequest.class;
                case FEED_LOG_CREATE -> FeedDtos.LogRequest.class;
                case CARE_RECORD_CREATE -> CareDtos.RecordRequest.class;
                case VACCINATION_RECORD_CREATE -> VaccinationDtos.RecordRequest.class;
                default -> throw new AppException(ErrorCode.INVALID_INPUT);
            };
            payload = mapper.treeToValue(operation.payload(), type);
            }
        } catch (RuntimeException ex) { throw new AppException(ErrorCode.INVALID_INPUT); }
        if (!validator.validate(payload).isEmpty()) throw new AppException(ErrorCode.INVALID_INPUT);
        String normalized = operation.type() + "|" + operation.entityId() + "|" + mapper.writeValueAsString(payload);
        try {
            String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(normalized.getBytes(StandardCharsets.UTF_8)));
            return new Prepared(operation.operationId(), operation.type(), operation.entityId(), payload, hash);
        } catch (NoSuchAlgorithmException ex) { throw new IllegalStateException("SHA-256 unavailable", ex); }
    }

    private boolean requiresEntityId(Type type) {
        return type == Type.GROWTH_RECORD_CREATE || type == Type.WORK_TASK_START
                || type == Type.WORK_TASK_PROGRESS || type == Type.WORK_TASK_COMPLETE;
    }
}
