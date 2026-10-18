package com.smartcattle.core_service.domain.business_tool.service;

import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.Stored;
import com.smartcattle.core_service.domain.business_tool.dto.DelegatedProposalDtos.Decision;
import com.smartcattle.core_service.domain.business_tool.repository.DelegatedProposalNotificationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Inbox changes participate in the caller's transaction; no provider delivery or background jobs. */
@Component @RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class DelegatedProposalNotificationPublisher {
    private final DelegatedProposalNotificationRepository notifications;
    public void created(Stored stored) { notifications.created(stored.proposal().farmId(), stored.proposal().id()); }
    public void decided(Stored stored) {
        if (stored.decision() == null) return;
        if (stored.decision() == Decision.WITHDRAW) {
            notifications.withdrawn(stored.proposal().farmId(), stored.proposal().id()); return;
        }
        notifications.requester(stored.proposal().farmId(), stored.proposal().id(), stored.requester().userId(), stored.decision().name(),
                "Yêu cầu đã được xử lý", "Chủ trang trại đã quyết định về yêu cầu của bạn. Mở chi tiết để xem trạng thái.");
    }
    public void succeeded(Stored stored) {
        notifications.requester(stored.proposal().farmId(), stored.proposal().id(), stored.requester().userId(), "SUCCEEDED",
                "Yêu cầu đã được thực thi", "Hệ thống đã ghi dữ liệu theo yêu cầu được chủ trang trại phê duyệt. Mở chi tiết để xem kết quả.");
    }
}
