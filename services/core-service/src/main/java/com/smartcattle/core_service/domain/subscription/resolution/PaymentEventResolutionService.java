package com.smartcattle.core_service.domain.subscription.resolution;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.api.PaymentResolutionOperatorAuthority;
import com.smartcattle.core_service.domain.subscription.repository.PaymentSettlementRepository;
import com.smartcattle.core_service.domain.subscription.resolution.PaymentEventResolutionDtos.Action;
import com.smartcattle.core_service.domain.subscription.resolution.PaymentEventResolutionDtos.Command;
import com.smartcattle.core_service.domain.subscription.resolution.PaymentEventResolutionDtos.Receipt;
import com.smartcattle.core_service.domain.subscription.resolution.PaymentEventResolutionDtos.Case;
import com.smartcattle.core_service.domain.subscription.resolution.PaymentEventResolutionRepository.Source;
import com.smartcattle.core_service.domain.subscription.service.PaymentSettlementService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Decisions about existing verified transfers only; never sends money, charges a provider or creates credit. */
@Service
@RequiredArgsConstructor
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class PaymentEventResolutionService {
    private final PaymentEventResolutionRepository repository;
    private final PaymentResolutionOperatorAuthority operators;
    private final PaymentSettlementRepository payments;
    private final PaymentSettlementService settlements;

    @Transactional
    public List<Case> queue(int limit,int offset) {
        if(limit<1 || limit>100 || offset<0 || offset>10000) throw new AppException(ErrorCode.INVALID_INPUT);
        operators.lockCurrentOperator();
        return repository.queue(limit,offset);
    }

    @Transactional
    public Receipt decide(UUID farm, UUID order, UUID event, String key, Command request) {
        if (farm==null || order==null || event==null || key==null || !key.matches("[A-Za-z0-9._:-]{1,128}")
                || request==null || request.action()==null || request.expectedVersion()==null || request.expectedVersion()<0
                || !request.reconciledAndUndisputed() || request.evidenceReference()==null
                || !request.evidenceReference().matches("[A-Za-z0-9._:-]{3,120}") || request.reason()==null
                || request.reason().isBlank() || request.reason().length()>500
                || (request.action()==Action.RECORD_REFUND && !request.transferVerified())) throw new AppException(ErrorCode.INVALID_INPUT);
        Source source=repository.lockSource(farm,order,event);
        // Never trust the principal captured before blocking on the financial rows.
        UUID actor=operators.lockCurrentOperator();
        String sourceFingerprint=hash(source.immutableSource());
        String fingerprint=hash(farm+":"+order+":"+event+":"+actor+":"+request.action()+":"+request.expectedVersion()
                +":"+hash(request.evidenceReference())+":"+hash(request.reason().strip()));
        var replay=repository.replay(farm,actor,key).orElse(null);
        if(replay!=null) {
            if(!replay.requestFingerprint().equals(fingerprint) || !replay.sourceFingerprint().equals(sourceFingerprint)) throw PaymentEventResolutionRepository.conflict();
            return replay.receipt();
        }
        var previous=repository.latest(event).orElse(null);
        long version=previous==null?0:previous.receipt().version();
        if(version!=request.expectedVersion() || (previous!=null && !previous.sourceFingerprint().equals(sourceFingerprint))
                || !source.identityValid() || repository.upgradeResolution(event)) throw PaymentEventResolutionRepository.conflict();
        String state;
        if(request.action()==Action.APPLY) {
            if(previous!=null || !source.primary() || "UPGRADE".equals(source.operation())
                    || !payments.resumeOrdinaryReconciliation(event)) throw PaymentEventResolutionRepository.conflict();
            if(!"APPLIED".equals(settlements.apply(event).state())) throw PaymentEventResolutionRepository.conflict();
            repository.fence(order);
            state="APPLIED";
        } else if(request.action()==Action.APPROVE_REFUND) {
            if(previous!=null || !refundable(source)) throw PaymentEventResolutionRepository.conflict();
            repository.approve(source);
            state="REFUND_APPROVED";
        } else {
            if(previous==null || !"REFUND_APPROVED".equals(previous.receipt().state()) || !refundable(source)) throw PaymentEventResolutionRepository.conflict();
            state="REFUND_RECORDED";
        }
        Receipt result=repository.append(source,actor,key,fingerprint,sourceFingerprint,version+1,state,request.evidenceReference(),request.reason().strip());
        if(request.action()==Action.RECORD_REFUND) repository.finishRefund(source);
        return result;
    }

    private boolean refundable(Source source) {
        if(source.primary()) return !"UPGRADE".equals(source.operation()) && !source.orderApplied()
                && "VERIFIED".equals(source.eventState())
                && Set.of("VERIFIED_PENDING_APPLY","RETRYABLE","REQUIRES_RECONCILIATION").contains(source.settlementStatus());
        return Set.of("REQUIRES_RECONCILIATION","REJECTED").contains(source.eventState());
    }
    private static String hash(String text) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8))); }
        catch(NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
