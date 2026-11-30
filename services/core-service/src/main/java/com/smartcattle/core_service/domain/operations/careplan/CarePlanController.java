package com.smartcattle.core_service.domain.operations.careplan;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.AssignRequest;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.CatchUp;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.CatchUpAssign;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.Day;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.DayItem;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.HandOut;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.HandOutRequest;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.Handover;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.Keeper;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.LotKeeping;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.KeepersRequest;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.Plan;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.PlanEdit;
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
    private final LotHandoverService handovers;
    private final VaccineCatchUpService catchUps;
    private final LotKeeperService keepers;
    private final PlanHandOutService handOut;
    @GetMapping("/care-plans/catch-up")
    public ApiResponse<List<CatchUp>> catchUp(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestParam LocalDate date) {return ok(catchUps.due(farm,date));}
    @PostMapping("/care-plans/catch-up/assign")
    public ApiResponse<List<CatchUp>> giveCatchUp(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody CatchUpAssign r) {return ok(catchUps.assign(farm,key,r));}
    @GetMapping("/care-plans/day")
    public ApiResponse<Day> day(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestParam LocalDate date) {return ok(days.day(farm,date));}
    @PostMapping("/care-plans/day/assign")
    public ApiResponse<DayItem> assign(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody AssignRequest r) {return ok(days.assign(farm,key,r));}
    /** Owner: hand the lots' plans out to their keepers (the web asks when the day's work opens). */
    @PostMapping("/care-plans/hand-out")
    public ApiResponse<HandOut> handOut(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@Valid @RequestBody HandOutRequest r) {return ok(handOut.run(farm,null,r.from(),r.days()));}
    @GetMapping("/production-batches/{id}/keepers")
    public ApiResponse<List<Keeper>> keepers(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {return ok(keepers.list(farm,id));}
    /**
     * Bàn giao lô: new keepers from a date, one handover done whole (the lot's work not started yet goes to them, the
     * rest stays and is told), once per Idempotency-Key; the next week is handed out after.
     */
    @PutMapping("/production-batches/{id}/keepers")
    public ApiResponse<Handover> setKeepers(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@PathVariable UUID id,@Valid @RequestBody KeepersRequest r) {
        return ok(handovers.apply(farm,id,key,r));
    }
    /** What a handover would do, nothing written. */
    @PostMapping("/production-batches/{id}/keepers/preview")
    public ApiResponse<Handover> previewKeepers(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @Valid @RequestBody KeepersRequest r) {
        return ok(handovers.preview(farm,id,r));
    }
    /** Who keeps each running lot (one worker, one lot): the owner's keeper picker locks the others' people. */
    @GetMapping("/lot-keepers")
    public ApiResponse<List<LotKeeping>> lotKeepers(@RequestHeader(value="X-Farm-Id",required=false) UUID farm) {
        return ok(keepers.keeping(farm));
    }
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
    public ApiResponse<Plan> apply(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,@Valid @RequestBody PlanRequest r) {
        var plan=service.apply(farm,id,r);
        // Another plan put on the lot: none of the work handed out from the one before stays.
        handOut.redo(farm,id,(date,slot)->true);
        return ok(plan);
    }
    @PostMapping("/production-batches/{id}/care-plan/check")
    public ApiResponse<SupplyCheck> check(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,@Valid @RequestBody PlanRequest r) {return ok(service.supplies(farm,id,r));}
    /** Owner: one stretch of the lot's plan changed from today on (Sửa lặp lại, Thêm việc on the lot's calendar). */
    @PostMapping("/production-batches/{id}/care-plan/edits")
    public ApiResponse<Plan> edit(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@RequestHeader(value="Idempotency-Key",required=false) String key,@PathVariable UUID id,@Valid @RequestBody PlanEdit r) {
        var plan=service.edit(farm,key,id,r);
        handOut.redo(farm,id,CarePlanService.touched(plan,r));
        return ok(plan);
    }
    @PatchMapping("/production-batches/{id}/care-plan")
    public ApiResponse<Plan> patchPlan(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,@Valid @RequestBody PlanPatch r) {
        var plan=service.patchPlan(farm,id,r);
        handOut.redo(farm,id,(date,slot)->false);
        return ok(plan);
    }
    @DeleteMapping("/production-batches/{id}/care-plan")
    public ApiResponse<Void> removePlan(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {
        handOut.dropAll(farm,id);
        service.removePlan(farm,id);
        return ok(null);
    }
    private static <T> ApiResponse<T> ok(T data) {return ApiResponse.success("SUCCESS","Operation completed successfully",data);}
}
