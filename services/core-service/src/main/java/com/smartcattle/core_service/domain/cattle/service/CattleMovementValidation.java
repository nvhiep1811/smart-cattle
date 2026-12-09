package com.smartcattle.core_service.domain.cattle.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.cattle.api.CattleMovementCheck;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.CattleResponse;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.Status;
import com.smartcattle.core_service.domain.cattle.repository.CattleRepository;
import com.smartcattle.core_service.domain.cattle.repository.CattleRepository.MovementDestination;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class CattleMovementValidation implements CattleMovementCheck {
    private final CattleRepository cattle;
    private final MessageSource messages;

    @Override
    @Transactional(propagation=Propagation.MANDATORY, noRollbackFor=AppException.class)
    public void validateMoveGroup(UUID farm, List<UUID> ids, UUID barn) {
        var target = destination(farm, barn);
        var cows = ids.stream().distinct().map(id -> cattle.get(farm, id)).toList();
        if (cows.stream().anyMatch(cow -> cow.status() != Status.ACTIVE))
            throw new AppException(ErrorCode.CONFLICT, "Every cow in the move must be active");
        UUID lot = commonLot(cows);
        long entering = cows.stream().filter(cow -> !Objects.equals(cow.barnId(), barn)).count();
        validate(target, lot, entering, !cows.isEmpty());
    }

    UUID commonLot(List<CattleResponse> cows) {
        UUID lot = cows.isEmpty() ? null : cows.getFirst().productionBatchId();
        if (cows.size() > 1 && (lot == null || cows.stream().anyMatch(cow -> !Objects.equals(lot, cow.productionBatchId()))))
            throw new AppException(ErrorCode.INVALID_INPUT, "Every cow in the move must belong to the same lot");
        return lot;
    }

    boolean validateDestination(UUID farm, UUID barn, UUID lot) {
        return validateDestination(farm, barn, lot, 1);
    }

    boolean validateDestination(UUID farm, UUID barn, UUID lot, long entering) {
        return validate(destination(farm, barn), lot, entering, true);
    }

    /** A regular vacant destination can join the cow's lot once the move is recorded. */
    private boolean validate(MovementDestination target, UUID lot, long entering, boolean hasTargets) {
        boolean vacant = false;
        if (!target.isolation() && hasTargets && (target.lotId() == null || !target.lotId().equals(lot))) {
            if (target.lotId() != null || target.occupancy() > 0) {
                var error = ErrorCode.BARN_HELD_BY_OTHER_LOT;
                throw new AppException(error, messages.getMessage("error." + error.getCode(), null,
                        error.getDefaultMessage(), LocaleContextHolder.getLocale()));
            }
            if (target.intakePending()) throw new AppException(ErrorCode.CONFLICT, "The barn has a pending intake");
            vacant = true;
        }
        if (!target.active() || entering > 0 && target.occupancy() + entering > target.capacity())
            throw new AppException(ErrorCode.CONFLICT, "The barn is inactive or has insufficient space for the move");
        return vacant;
    }

    private MovementDestination destination(UUID farm, UUID barn) {
        return cattle.movementDestination(farm, barn)
                .orElseThrow(() -> new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found in selected farm"));
    }
}
