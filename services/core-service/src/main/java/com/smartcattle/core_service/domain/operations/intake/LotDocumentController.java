package com.smartcattle.core_service.domain.operations.intake;

import com.smartcattle.core_service.common.ApiResponse;
import com.smartcattle.core_service.domain.operations.intake.LotDocumentDtos.CreateRequest;
import com.smartcattle.core_service.domain.operations.intake.LotDocumentDtos.Document;
import com.smartcattle.core_service.domain.operations.intake.LotDocumentDtos.LotCreateRequest;
import com.smartcattle.core_service.domain.operations.intake.LotDocumentDtos.PagesRequest;
import com.smartcattle.core_service.domain.operations.intake.LotDocumentDtos.RenameRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Tủ hồ sơ của lô: an intake's purchase papers, and the lot's once the intake is accepted. */
@RestController
@RequiredArgsConstructor
public class LotDocumentController {
    private final LotDocumentService documents;

    @PostMapping("/work-tasks/{task}/intake/documents")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Document> create(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm, @PathVariable UUID task,
            @RequestHeader(value = "Idempotency-Key", required = false) String key, @Valid @RequestBody CreateRequest r) {
        return ApiResponse.success("SUCCESS", "Paper kept", documents.create(farm, task, key, r));
    }

    @PostMapping("/work-tasks/{task}/intake/documents/{id}/pages")
    public ApiResponse<Document> pages(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm, @PathVariable UUID task,
            @PathVariable UUID id, @RequestHeader(value = "Idempotency-Key", required = false) String key, @Valid @RequestBody PagesRequest r) {
        return ApiResponse.success("SUCCESS", "Pages added", documents.addPages(farm, task, id, key, r));
    }

    @DeleteMapping("/work-tasks/{task}/intake/documents/{id}")
    public ApiResponse<List<Document>> remove(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm, @PathVariable UUID task,
            @PathVariable UUID id) {
        return ApiResponse.success("SUCCESS", "Paper set aside", documents.remove(farm, task, id));
    }

    @GetMapping("/work-tasks/{task}/intake/documents")
    public ApiResponse<List<Document>> ofIntake(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm, @PathVariable UUID task) {
        return ApiResponse.success("SUCCESS", "Papers retrieved", documents.ofIntake(farm, task));
    }

    @GetMapping("/production-batches/{lot}/documents")
    public ApiResponse<List<Document>> ofLot(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm, @PathVariable UUID lot) {
        return ApiResponse.success("SUCCESS", "Papers retrieved", documents.ofLot(farm, lot));
    }

    @PostMapping("/production-batches/{lot}/documents")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Document> createForLot(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm,
            @PathVariable UUID lot, @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @Valid @RequestBody LotCreateRequest r) {
        return ApiResponse.success("SUCCESS", "Paper kept", documents.createForLot(farm, lot, key, r));
    }

    @PatchMapping("/lot-documents/{id}")
    public ApiResponse<Document> rename(@RequestHeader(value = "X-Farm-Id", required = false) UUID farm, @PathVariable UUID id,
            @RequestHeader(value = "Idempotency-Key", required = false) String key, @Valid @RequestBody RenameRequest r) {
        return ApiResponse.success("SUCCESS", "Paper renamed", documents.rename(farm, id, key, r));
    }
}
