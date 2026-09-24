package com.smartcattle.core_service.domain.operations.expense;

import com.smartcattle.core_service.common.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;
import java.time.LocalDate;
import com.smartcattle.core_service.common.paging.PageResponse;
import static com.smartcattle.core_service.domain.operations.expense.ExpenseDtos.*;

@RestController
@RequestMapping("/expense-records")
@RequiredArgsConstructor
public class ExpenseController {
    private final ExpenseService service;
    @PostMapping @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Expense> create(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody CreateRequest request) {
        return ApiResponse.success("SUCCESS","Operation completed successfully",service.create(farm,key,request));
    }
    @GetMapping
    public ApiResponse<PageResponse<Expense>> list(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {return ok(service.list(farm,page,size));}
    @GetMapping("/{id}")
    public ApiResponse<Expense> get(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id) {return ok(service.get(farm,id));}
    @GetMapping("/total")
    public ApiResponse<Total> total(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,
            @RequestParam LocalDate from,@RequestParam LocalDate to) {return ok(service.total(farm,from,to));}
    @PatchMapping("/{id}")
    public ApiResponse<Expense> patch(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody PatchRequest r) {return ok(service.patch(farm,id,key,r));}
    @PostMapping("/{id}/void")
    public ApiResponse<Expense> voidExpense(@RequestHeader(value="X-Farm-Id",required=false) UUID farm,@PathVariable UUID id,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody VoidRequest r) {return ok(service.voidExpense(farm,id,key,r));}
    private static <T> ApiResponse<T> ok(T result) {return ApiResponse.success("SUCCESS","Operation completed successfully",result);}
}
