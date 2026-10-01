package com.smartcattle.core_service.domain.support;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.cattle.service.CattleCommandGuard;
import com.smartcattle.core_service.domain.support.SupportTicketDtos.CreateRequest;
import com.smartcattle.core_service.domain.support.SupportTicketDtos.Detail;
import com.smartcattle.core_service.domain.support.SupportTicketDtos.Status;
import com.smartcattle.core_service.domain.support.SupportTicketDtos.Summary;
import jakarta.validation.Validator;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class SupportTicketService {
    private final CattleCommandGuard guard;
    private final SupportTicketRepository tickets;
    private final SupportTicketEmailPublisher emails;
    private final Validator validator;

    @Transactional
    public Detail create(UUID farm, String key, CreateRequest request) {
        UUID creator = guard.authorize(farm, false);
        if (request == null || !validator.validate(request).isEmpty()) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        CreateRequest normalized = new CreateRequest(request.title().strip(), request.content().strip(), request.category(), request.priority());
        return guard.execute(farm, false, "POST", "/support-tickets", key, normalized, Detail.class,
                () -> {
                    Detail created = tickets.create(farm, creator, normalized);
                    emails.created(created.id());
                    return created;
                });
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<Summary> list(UUID farm, Status status, int page, int size) {
        UUID creator = guard.authorize(farm, false);
        PageResponse.validate(page, size);
        return PageResponse.of(tickets.listMine(farm, creator, status, size, (long) page * size),
                page, size, tickets.countMine(farm, creator, status));
    }

    @Transactional(readOnly = true)
    public Detail get(UUID farm, UUID id) {
        return tickets.findMine(farm, guard.authorize(farm, false), id).orElseThrow(SupportTicketNotFoundException::new);
    }
}
