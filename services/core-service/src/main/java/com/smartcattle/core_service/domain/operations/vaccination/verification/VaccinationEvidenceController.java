package com.smartcattle.core_service.domain.operations.vaccination.verification;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VaccinationEvidenceDtos.Declare;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VaccinationEvidenceDtos.EvidenceView;
import jakarta.validation.Valid;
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
public class VaccinationEvidenceController {
    private final VaccinationEvidenceService service;
    @PostMapping("/vaccination-execution-sessions/{id}/evidence") @ResponseStatus(HttpStatus.CREATED)
    @RateLimit(limit=30,actorScoped=true,keyPrefix="vaccination-evidence:write:")
    public ApiResponse<EvidenceView> declare(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody Declare request) {
        return ApiResponse.success("SUCCESS","Evidence recorded",service.declare(farm,id,key,request));
    }
    @GetMapping("/vaccination-execution-sessions/{id}/evidence")
    @RateLimit(limit=120,actorScoped=true,keyPrefix="vaccination-evidence:read:")
    public ApiResponse<PageResponse<EvidenceView>> list(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return ApiResponse.success("SUCCESS","Private evidence",service.list(farm,id,page,size));
    }
}
