package com.smartcattle.core_service.domain.operations.careplan;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.AssignRequest;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.CatchUp;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.CatchUpAssign;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.Day;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.DayItem;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.Plan;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.PlanPatch;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.PlanRequest;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.Template;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.TemplateRequest;
import com.smartcattle.core_service.domain.operations.inventory.InventoryDtos.SupplyCheck;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController @RequiredArgsConstructor
public class CarePlanController {
    private final CarePlanService service;
    private final CarePlanDayService days;
    private final VaccineCatchUpService catchUps;
    @GetMapping("/care-plans/catch-up")
    public ApiResponse<List<CatchUp>> catchUp(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestParam LocalDate date) {return ok(catchUps.due(farm,date));}
    @PostMapping("/care-plans/catch-up/assign")
    public ApiResponse<List<CatchUp>> giveCatchUp(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody CatchUpAssign r) {return ok(catchUps.assign(farm,key,r));}
    @GetMapping("/care-plans/day")
    public ApiResponse<Day> day(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestParam LocalDate date) {return ok(days.day(farm,date));}
    @PostMapping("/care-plans/day/assign")
    public ApiResponse<DayItem> assign(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody AssignRequest r) {return ok(days.assign(farm,key,r));}
    @GetMapping("/care-templates")
    public ApiResponse<List<Template>> templates(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestParam(defaultValue="LOT") String scope) {return ok(service.templates(farm,scope));}
    @PostMapping("/care-templates") @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Template> create(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody TemplateRequest r) {return ok(service.create(farm,key,r));}
    @GetMapping("/care-templates/{id}")
    public ApiResponse<Template> template(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {return ok(service.template(farm,id));}
    @PutMapping("/care-templates/{id}")
    public ApiResponse<Template> replace(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,@Valid @RequestBody TemplateRequest r) {return ok(service.replace(farm,id,r));}
    @DeleteMapping("/care-templates/{id}")
    public ApiResponse<Void> delete(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {service.delete(farm,id);return ok(null);}
    @GetMapping("/care-plans")
    public ApiResponse<List<Plan>> plans(@RequestHeader(value="X-Farm-Id",required=false) UUID farm) {return ok(service.plans(farm));}
    @GetMapping("/production-batches/{id}/care-plan")
    public ApiResponse<Plan> plan(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {return ok(service.plan(farm,id));}
    @PutMapping("/production-batches/{id}/care-plan")
    public ApiResponse<Plan> apply(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,@Valid @RequestBody PlanRequest r) {return ok(service.apply(farm,id,r));}
    @PostMapping("/production-batches/{id}/care-plan/check")
    public ApiResponse<SupplyCheck> check(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,@Valid @RequestBody PlanRequest r) {return ok(service.supplies(farm,id,r));}
    @PatchMapping("/production-batches/{id}/care-plan")
    public ApiResponse<Plan> patchPlan(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,@Valid @RequestBody PlanPatch r) {return ok(service.patchPlan(farm,id,r));}
    @DeleteMapping("/production-batches/{id}/care-plan")
    public ApiResponse<Void> removePlan(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {service.removePlan(farm,id);return ok(null);}
    private static <T> ApiResponse<T> ok(T data) {return ApiResponse.success("SUCCESS","Operation completed successfully",data);}
}
