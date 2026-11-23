package com.smartcattle.core_service.domain.platform.payment;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.common.paging.PageResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Subscription orders across every farm, newest first (SUPER_ADMIN only; read-only). */
@RestController
@RequiredArgsConstructor
@RequestMapping("/admin/payments")
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class PlatformOrderController {
    private final PlatformOrderRepository orders;

    @GetMapping
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ApiResponse<PageResponse<PlatformOrderView>> list(@RequestParam(defaultValue = "0") int page,
                                                            @RequestParam(defaultValue = "20") int size) {
        PageResponse.validate(page, size);
        return ApiResponse.success("Subscription orders retrieved",
                PageResponse.of(orders.list(size, (long) page * size), page, size, orders.count()));
    }
}
