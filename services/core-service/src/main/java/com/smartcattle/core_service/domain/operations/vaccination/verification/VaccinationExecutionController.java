package com.smartcattle.core_service.domain.operations.vaccination.verification;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.CreateSession;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.OpenSession;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.RecordVerification;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.SessionView;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class VaccinationExecutionController {
    private final VaccinationExecutionService service;
    private final VaccinationVerificationReadService verification;
    @PostMapping("/vaccination-execution-sessions") @ResponseStatus(HttpStatus.CREATED)
    @RateLimit(limit=30,actorScoped=true,keyPrefix="vaccination-verification:write:")
    public ApiResponse<SessionView> create(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody CreateSession request) {
        return ok(service.create(farm,key,request));
    }
    @PostMapping("/vaccination-execution-sessions/{id}/open")
    @RateLimit(limit=30,actorScoped=true,keyPrefix="vaccination-verification:write:")
    public ApiResponse<SessionView> open(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody OpenSession request) {
        return ok(service.open(farm,id,key,request));
    }
    @GetMapping("/vaccination-execution-sessions/{id}")
    @RateLimit(limit=120,actorScoped=true,keyPrefix="vaccination-verification:read:")
    public ApiResponse<SessionView> get(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {return ok(service.get(farm,id));}
    @GetMapping("/vaccination-execution-sessions")
    @RateLimit(limit=120,actorScoped=true,keyPrefix="vaccination-verification:read:")
    public ApiResponse<PageResponse<SessionView>> list(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {return ok(service.list(farm,page,size));}
    @GetMapping("/vaccination-records/verification")
    @RateLimit(limit=120,actorScoped=true,keyPrefix="vaccination-verification:read:")
    public ApiResponse<Map<UUID,RecordVerification>> records(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestParam List<UUID> recordIds) {return ok(verification.forRecords(farm,recordIds));}
    private static <T> ApiResponse<T> ok(T data) {return ApiResponse.success("SUCCESS","Operation completed successfully",data);}
}
