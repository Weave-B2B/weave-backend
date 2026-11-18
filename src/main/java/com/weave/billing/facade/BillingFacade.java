package com.weave.billing.facade;

import com.weave.agreement.dto.AgreementItemView;
import com.weave.agreement.facade.AgreementFacade;
import com.weave.billing.domain.BillingEligibilityStatus;
import com.weave.billing.dto.AgreementBillingSummary;
import com.weave.billing.dto.ExecutionStatusView;
import com.weave.billing.dto.ProjectUnbilledSummary;
import com.weave.billing.entity.BillingCandidate;
import com.weave.billing.repository.BillingCandidateRepository;
import com.weave.billing.repository.ExecutionRepository;
import com.weave.billing.repository.InvoiceItemRepository;
import com.weave.global.exception.BusinessException;
import com.weave.global.exception.GlobalErrorCode;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * F파트가 다른 파트에 공개하는 유일한 진입점.
 * 다른 파트는 billing의 entity/repository/service를 직접 쓰지 말고 이 클래스만 호출한다.
 * 반환 타입은 entity가 아니라 com.weave.billing.dto 의 DTO(또는 ID)로 한다.
 */
@Component
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class BillingFacade {

    private static final BigDecimal PERCENT = BigDecimal.valueOf(100);
    private static final int AMOUNT_SCALE = 2;

    private final ExecutionRepository executionRepository;
    private final BillingCandidateRepository candidateRepository;
    private final InvoiceItemRepository invoiceItemRepository;
    private final AgreementFacade agreementFacade;

    /** 다른 파트: 합의 항목에 실행이 등록된 경우 현재 상태를 반환한다. */
    public Optional<ExecutionStatusView> findExecutionStatus(UUID agreementItemId) {
        return executionRepository.findByAgreementItemId(agreementItemId)
                .map(execution -> new ExecutionStatusView(execution.getExecutionId(),
                        execution.getAgreementItemId(), execution.getExecutionStatus(),
                        execution.getAuthorizedAt(), execution.getCompletedDate()));
    }

    /** 다른 파트: 합의액 대비 실제 발행액과 잔액을 조회한다. 청구서 초안은 발행액에서 제외한다. */
    public AgreementBillingSummary getAgreementBillingSummary(UUID agreementItemId) {
        var agreementItem = agreementFacade.getAgreementItem(agreementItemId);
        var candidate = candidateRepository.findByAgreementItemId(agreementItemId);
        BigDecimal issued = candidate
                .map(value -> invoiceItemRepository.sumIssuedByCandidateId(value.getBillingCandidateId()))
                .orElse(BigDecimal.ZERO.setScale(2));
        if (issued.compareTo(agreementItem.agreedAmount()) > 0) {
            throw new BusinessException(GlobalErrorCode.CONFLICT,
                    "실제 발행액이 최종 합의액을 초과한 데이터가 존재합니다.");
        }
        return new AgreementBillingSummary(agreementItemId,
                candidate.map(value -> value.getBillingCandidateId()).orElse(null),
                candidate.map(value -> value.getEligibilityStatus()).orElse(null),
                agreementItem.agreedAmount(), issued, agreementItem.agreedAmount().subtract(issued));
    }

    /**
     * A 등: 프로젝트의 통화별 미청구 금액과 청구 가능 건수를 조회한다.
     *
     * <p>청구 가능 후보({@link BillingEligibilityStatus#ELIGIBLE})만 대상으로, 한도(합의액 × 청구 비율)에서
     * 기발행액을 뺀 잔액이 0보다 큰 건을 합산한다. 한도 계산은 BillingService.candidateLimit()과 같은 규칙을 쓴다.
     * 합의 항목 통화가 프로젝트 통화와 다를 수 있으므로 통화별로 나누고, 통화 이름 순으로 돌려준다.</p>
     */
    public List<ProjectUnbilledSummary> getProjectUnbilledSummary(UUID projectId) {
        List<BillingCandidate> candidates = candidateRepository
                .findByProjectIdAndEligibilityStatus(projectId, BillingEligibilityStatus.ELIGIBLE);
        Map<String, ProjectUnbilledSummary> byCurrency = new LinkedHashMap<>();
        for (BillingCandidate candidate : candidates) {
            AgreementItemView agreementItem = agreementFacade.getAgreementItem(candidate.getAgreementItemId());
            BigDecimal remaining = limit(agreementItem.agreedAmount(), candidate.getBillingRatio())
                    .subtract(invoiceItemRepository.sumIssuedByCandidateId(candidate.getBillingCandidateId()));
            if (remaining.signum() <= 0) {
                continue;
            }
            ProjectUnbilledSummary current = byCurrency.get(agreementItem.currency());
            if (current == null) {
                byCurrency.put(agreementItem.currency(), new ProjectUnbilledSummary(
                        agreementItem.currency(), remaining.setScale(AMOUNT_SCALE, RoundingMode.HALF_UP), 1L));
            } else {
                byCurrency.put(agreementItem.currency(), new ProjectUnbilledSummary(
                        current.currency(), current.amount().add(remaining).setScale(AMOUNT_SCALE, RoundingMode.HALF_UP),
                        current.billableCount() + 1L));
            }
        }
        List<ProjectUnbilledSummary> summaries = new ArrayList<>(byCurrency.values());
        summaries.sort((left, right) -> left.currency().compareTo(right.currency()));
        return summaries;
    }

    /** 청구 한도(합의액 × 청구 비율). BillingService.candidateLimit()과 같은 계산이다. */
    private BigDecimal limit(BigDecimal agreedAmount, BigDecimal billingRatio) {
        return agreedAmount.multiply(billingRatio).divide(PERCENT, AMOUNT_SCALE, RoundingMode.HALF_UP);
    }
}
