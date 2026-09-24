package com.smartcattle.core_service.common.paging;

import com.smartcattle.core_service.common.exception.*;
import java.util.List;

public record PageResponse<T>(List<T> items, PageMetadata page) {
    public record PageMetadata(int page, int size, long totalElements, long totalPages) { }
    public static void validate(int page, int size) {
        if (page < 0 || size < 1 || size > 50) throw new AppException(ErrorCode.INVALID_INPUT);
    }
    public static <T> PageResponse<T> of(List<T> rows, int page, int size, long total) {
        return new PageResponse<>(rows, new PageMetadata(page, size, total, (total + size - 1) / size));
    }
}
