package com.smartcattle.core_service.domain.operations.health;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.attachment.api.AttachmentBindings;
import com.smartcattle.core_service.domain.attachment.api.AttachmentContext.*;
import com.smartcattle.core_service.domain.attachment.api.AttachmentDtos.FileSummary;
import com.smartcattle.core_service.domain.operations.health.LateHealthReports.*;
import com.smartcattle.core_service.domain.operations.shared.OperationsPolicy;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.valid;

@Service
@RequiredArgsConstructor
public class LateHealthReportService {
    private final FarmCommandGuard guard;
    private final LateHealthReportRepository reports;
    private final OperationsPolicy policy;
    private final AttachmentBindings bindings;
    private final LateHealthPhotoHandler photos;

    @Transactional
    public List<FileSummary> bind(UUID farm, UUID report, List<UUID> ids) {
        var caller = new Caller(guard.lock(farm, false), farm, AccessChannel.TENANT);
        bindings.bind(caller, new BindingTarget(farm, photos.purpose(), report, ids.getFirst()), ids);
        return photos.list(caller, report);
    }

    @Transactional(readOnly = true)
    public List<FileSummary> photos(UUID farm, UUID report) {
        return photos.list(new Caller(guard.authorize(farm, false), farm, AccessChannel.TENANT), report);
    }

    @Transactional
    public Receipt submit(UUID farm, String key, Submission request) {
        return guard.execute(farm, false, "POST", "/late-health-reports", key, request, Receipt.class, () -> {
            var observation = request.observation();
            var sale = reports.requireSale(farm, observation.cattleId());
            policy.actual(observation.observedAt());
            valid(observation.signs() == null || observation.signs().stream().allMatch(sign -> sign.length() <= 100),
                    "Invalid sign code");
            return reports.save(farm, sale, guard.authorize(farm, false), request);
        });
    }

    @Transactional(readOnly = true)
    public List<Item> list(UUID farm, boolean reviewed, int page) {
        guard.authorize(farm, true);
        valid(page >= 0 && page <= 100000, "Invalid page");
        return reports.list(farm, reviewed, page);
    }

    @Transactional
    public Receipt review(UUID farm, UUID id, String key, Review review) {
        return guard.execute(farm, true, "POST", "/late-health-reports/" + id + "/review", key,
                review, Receipt.class, () -> {
                    reports.markReviewed(farm, id, guard.authorize(farm, true), review.note().strip());
                    return new Receipt(id);
                });
    }
}
