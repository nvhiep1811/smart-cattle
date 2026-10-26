package com.smartcattle.core_service.domain.operations.vaccination.verification;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.SampleView;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.SessionView;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.Submit;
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
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/vaccination-execution-sessions/{id}")
@RequiredArgsConstructor
public class VaccinationSubmissionController {
    private final VaccinationSubmissionService service;
    @PostMapping("/submissions")
    @RateLimit(limit=30,actorScoped=true,keyPrefix="vaccination-verification:write:")
    public ApiResponse<SessionView> submit(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody Submit request) {
        return ApiResponse.success("SUCCESS","Vaccination cohort submitted",service.submit(farm,id,key,request));
    }
    @GetMapping("/samples")
    @RateLimit(limit=120,actorScoped=true,keyPrefix="vaccination-verification:read:")
    public ApiResponse<List<SampleView>> samples(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {
        return ApiResponse.success("SUCCESS","Review samples loaded",service.samples(farm,id));
    }
}
