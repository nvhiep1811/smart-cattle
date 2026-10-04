package com.smartcattle.core_service.domain.operations.vaccination.verification;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.cattle.service.CattleCommandGuard;
import com.smartcattle.core_service.domain.operations.shared.OperationsPolicy;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.CreateLot;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.LotView;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.valid;

@Service
@RequiredArgsConstructor
public class VaccineLotService {
    private final VaccineLotRepository repository;
    private final CattleCommandGuard guard;
    private final OperationsPolicy policy;
    private final VaccinationSessionAccess access;
    @Transactional public LotView create(UUID farm, String key, CreateLot request) {
        guard.lock(farm,true);access.requireOwner(farm);
        return guard.execute(farm, true, "POST", "/vaccine-lots", key, request, LotView.class, () -> {
            valid(request.productCode()!=null && !request.productCode().isBlank() && request.productCode().length()<=100, "Product code is required");
            valid(request.lotNumber()!=null && !request.lotNumber().isBlank() && request.lotNumber().length()<=100, "Lot number is required");
            valid(request.expiryDate()!=null && request.unit()!=null, "Lot expiry and unit are required");
            valid(request.labelDoseReference()!=null && !request.labelDoseReference().isBlank() && request.labelDoseReference().length()<=500,
                    "A label dose reference is required; dosage text is not converted automatically");
            if (request.openedAt()!=null) policy.actual(request.openedAt());
            if (request.mixedAt()!=null) policy.actual(request.mixedAt());
            valid(request.openedAt()==null || request.mixedAt()==null || !request.mixedAt().isBefore(request.openedAt()), "Mixed time cannot precede opened time");
            return repository.create(farm, guard.authorize(farm, true), request);
        });
    }
    @Transactional(readOnly=true) public PageResponse<LotView> list(UUID farm, int page, int size) {
        access.requireMember(farm);
        return repository.list(farm, page, size);
    }
}
