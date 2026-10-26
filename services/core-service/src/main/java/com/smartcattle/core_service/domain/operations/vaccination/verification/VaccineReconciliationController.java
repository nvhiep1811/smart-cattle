package com.smartcattle.core_service.domain.operations.vaccination.verification;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.Allocate;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.ConfirmMovement;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.Movement;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.MovementView;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.ReconciliationLine;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.SessionView;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/vaccination-execution-sessions/{id}")
@RequiredArgsConstructor
public class VaccineReconciliationController {
    private final VaccineReconciliationService service;
    @PostMapping("/movements")
    @RateLimit(limit=30,actorScoped=true,keyPrefix="vaccination-verification:write:")
    public ApiResponse<SessionView> move(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody Movement request) {
        return ok(service.move(farm,id,key,request));
    }
    @PostMapping("/allocations")
    @RateLimit(limit=30,actorScoped=true,keyPrefix="vaccination-verification:write:")
    public ApiResponse<SessionView> allocate(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody Allocate request) {
        return ok(service.allocate(farm,id,key,request));
    }
    @PostMapping("/movements/{movementId}/confirm")
    @RateLimit(limit=30,actorScoped=true,keyPrefix="vaccination-verification:write:")
    public ApiResponse<SessionView> confirm(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @PathVariable UUID movementId,@RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody ConfirmMovement request) {
        return ok(service.confirm(farm,id,movementId,key,request));
    }
    @GetMapping("/reconciliation")
    @RateLimit(limit=120,actorScoped=true,keyPrefix="vaccination-verification:read:")
    public ApiResponse<List<ReconciliationLine>> reconcile(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {
        return ok(service.reconcile(farm,id));
    }
    @GetMapping("/movements")
    @RateLimit(limit=120,actorScoped=true,keyPrefix="vaccination-verification:read:")
    public ApiResponse<PageResponse<MovementView>> movements(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return ok(service.movements(farm,id,page,size));
    }
    private static <T> ApiResponse<T> ok(T data) {return ApiResponse.success("SUCCESS","Material declaration processed",data);}
}
