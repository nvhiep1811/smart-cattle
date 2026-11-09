package com.smartcattle.core_service.domain.operations.healthcase;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.domain.operations.healthcase.HealthCaseDtos.CaseDetail;
import com.smartcattle.core_service.domain.operations.healthcase.HealthCaseDtos.CaseSummary;
import com.smartcattle.core_service.domain.operations.healthcase.HealthCaseDtos.DecisionRequest;
import com.smartcattle.core_service.domain.operations.healthcase.HealthCaseDtos.SimilarCases;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

// Contract: docs/api/openapi-health-cases-v1.yaml. Owners only.
@RestController @RequiredArgsConstructor
public class HealthCaseController {
    private final HealthCaseService service;
    private final TreatmentPlanService plans;
    private final CaseReturnService returns;
    private final CaseDecisionService decisions;
    @GetMapping("/health-cases")
    public ApiResponse<List<CaseSummary>> list(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestParam(defaultValue="OPEN") String view) {return ok(service.list(farm,view));}
    @GetMapping("/health-signs")
    public ApiResponse<List<HealthSigns.Sign>> signs(@RequestHeader(value="X-Farm-Id",required=false) UUID farm) {return ok(HealthSigns.SIGNS);}
    @GetMapping("/health-cases/states")
    public ApiResponse<List<HealthCaseDtos.CowState>> states(@RequestHeader(value="X-Farm-Id",required=false) UUID farm) {return ok(service.states(farm));}
    @GetMapping("/health-cases/work")
    public ApiResponse<List<HealthCaseDtos.WorkItem>> work(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestParam java.time.LocalDate date) {return ok(plans.work(farm,date));}
    @GetMapping("/health-cases/{id}")
    public ApiResponse<CaseDetail> detail(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {return ok(service.detail(farm,id));}
    @GetMapping("/health-cases/{id}/similar")
    public ApiResponse<SimilarCases> similar(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {return ok(service.similar(farm,id));}
    @PostMapping("/health-cases/{id}/plan")
    public ApiResponse<CaseDetail> plan(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody HealthCaseDtos.PlanRequest r) {return ok(plans.apply(farm,id,key,r));}
    @GetMapping("/health-cases/{id}/day")
    public ApiResponse<List<HealthCaseDtos.PlanItem>> day(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestParam java.time.LocalDate date) {return ok(plans.day(farm,id,date));}
    @PostMapping("/health-cases/{id}/assign")
    public ApiResponse<HealthCaseDtos.PlanItem> assign(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody HealthCaseDtos.AssignRequest r) {return ok(plans.assign(farm,id,key,r));}
    @PostMapping("/health-cases/{id}/return")
    public ApiResponse<CaseDetail> giveReturn(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody HealthCaseDtos.ReturnRequest r) {return ok(returns.give(farm,id,key,r));}
    @PostMapping("/health-cases/{id}/decision")
    public ApiResponse<CaseDetail> decide(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody DecisionRequest r) {return ok(decisions.decide(farm,id,key,r));}
    private static <T> ApiResponse<T> ok(T data) {return ApiResponse.success("SUCCESS","Operation completed successfully",data);}
}
