package com.smartcattle.core_service.domain.operations.vaccination.verification;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.annotation.RateLimit;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.DesignateReviewer;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.Amendment;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.Resolve;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.Review;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.ReviewView;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.CohortRecordView;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.ReviewerView;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.SessionView;
import jakarta.validation.Valid;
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
public class VaccinationReviewController {
    private final VaccinationReviewService service;
    private final VaccinationAmendmentService amendments;
    @GetMapping("/cohort-records") @RateLimit(limit=120,actorScoped=true,keyPrefix="vaccination-verification:read:")
    public ApiResponse<PageResponse<CohortRecordView>> cohortRecords(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return ApiResponse.success("SUCCESS","Current review cohort loaded",service.cohortRecords(farm,id,page,size));
    }
    @GetMapping("/reviewers") @RateLimit(limit=120,actorScoped=true,keyPrefix="vaccination-verification:read:")
    public ApiResponse<ReviewerView> designation(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {
        return ApiResponse.success("SUCCESS","Current reviewer loaded",service.designation(farm,id));
    }
    @PostMapping("/amendments") @RateLimit(limit=30,actorScoped=true,keyPrefix="vaccination-verification:write:")
    public ApiResponse<SessionView> amend(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody Amendment request) {
        return ApiResponse.success("SUCCESS","Versioned amendment recorded",amendments.amend(farm,id,key,request));
    }
    @PostMapping("/reviewers") @RateLimit(limit=30,actorScoped=true,keyPrefix="vaccination-verification:write:")
    public ApiResponse<SessionView> designate(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody DesignateReviewer request) {
        return ApiResponse.success("SUCCESS","Reviewer designated",service.designate(farm,id,key,request));
    }
    @PostMapping("/reviews") @RateLimit(limit=30,actorScoped=true,keyPrefix="vaccination-verification:write:")
    public ApiResponse<SessionView> review(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody Review request) {
        return ApiResponse.success("SUCCESS","Independent review recorded",service.review(farm,id,key,request));
    }
    @PostMapping("/resolutions") @RateLimit(limit=30,actorScoped=true,keyPrefix="vaccination-verification:write:")
    public ApiResponse<SessionView> resolve(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody Resolve request) {
        return ApiResponse.success("SUCCESS","Verification resolution recorded",service.resolve(farm,id,key,request));
    }
    @GetMapping("/reviews") @RateLimit(limit=120,actorScoped=true,keyPrefix="vaccination-verification:read:")
    public ApiResponse<PageResponse<ReviewView>> history(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {
        return ApiResponse.success("SUCCESS","Review history loaded",service.history(farm,id,page,size));
    }
}
