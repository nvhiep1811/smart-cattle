package com.smartcattle.core_service.domain.operations.vaccination.verification;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.CreateLot;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.LotView;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class VaccineLotController {
    private final VaccineLotService service;
    @PostMapping("/vaccine-lots") @ResponseStatus(HttpStatus.CREATED)
    @RateLimit(limit=30,actorScoped=true,keyPrefix="vaccination-verification:write:")
    public ApiResponse<LotView> create(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestHeader(value="Idempotency-Key",required=false) String key, @Valid @RequestBody CreateLot request) {
        return ApiResponse.success("SUCCESS", "Vaccine lot created", service.create(farm,key,request));
    }
    @GetMapping("/vaccine-lots")
    @RateLimit(limit=120,actorScoped=true,keyPrefix="vaccination-verification:read:")
    public ApiResponse<PageResponse<LotView>> list(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestParam(defaultValue="0") int page, @RequestParam(defaultValue="20") int size) {
        return ApiResponse.success("SUCCESS", "Vaccine lots loaded", service.list(farm,page,size));
    }
}
