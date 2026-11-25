package com.weave.billing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.weave.agreement.domain.ChargeType;
import com.weave.agreement.domain.CommercialDecision;
import com.weave.agreement.dto.AgreementItemView;
import com.weave.agreement.facade.AgreementFacade;
import com.weave.billing.domain.BillingEligibilityStatus;
import com.weave.billing.dto.ProjectUnbilledSummary;
import com.weave.billing.entity.BillingCandidate;
import com.weave.billing.facade.BillingFacade;
import com.weave.billing.repository.BillingCandidateRepository;
import com.weave.billing.repository.ExecutionRepository;
import com.weave.billing.repository.InvoiceItemRepository;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class BillingFacadeTest {

    @Test
    void 합의액에서_실제_발행액만_차감한다() {
        var executions = mock(ExecutionRepository.class);
        var candidates = mock(BillingCandidateRepository.class);
        var invoiceItems = mock(InvoiceItemRepository.class);
        var agreements = mock(AgreementFacade.class);
        var facade = new BillingFacade(executions, candidates, invoiceItems, agreements);
        UUID itemId = UUID.randomUUID();
        UUID candidateId = UUID.randomUUID();
        BillingCandidate candidate = mock(BillingCandidate.class);
        when(agreements.getAgreementItem(itemId)).thenReturn(new AgreementItemView(
                itemId, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                new BigDecimal("100.00"), "KRW", ChargeType.PAID,
                CommercialDecision.PAID, true, true, OffsetDateTime.now()));
        when(candidates.findByAgreementItemId(itemId)).thenReturn(Optional.of(candidate));
        when(candidate.getBillingCandidateId()).thenReturn(candidateId);
        when(candidate.getEligibilityStatus()).thenReturn(BillingEligibilityStatus.ELIGIBLE);
        when(invoiceItems.sumIssuedByCandidateId(candidateId)).thenReturn(new BigDecimal("40.00"));

        var result = facade.getAgreementBillingSummary(itemId);

        assertEquals(new BigDecimal("40.00"), result.issuedAmount());
        assertEquals(new BigDecimal("60.00"), result.remainingAmount());
    }

    @Test
    void 프로젝트_미청구는_청구가능_후보의_잔액만_통화별로_합산한다() {
        var executions = mock(ExecutionRepository.class);
        var candidates = mock(BillingCandidateRepository.class);
        var invoiceItems = mock(InvoiceItemRepository.class);
        var agreements = mock(AgreementFacade.class);
        var facade = new BillingFacade(executions, candidates, invoiceItems, agreements);
        UUID projectId = UUID.randomUUID();

        // 100,000 × 100% - 40,000 = 60,000 / 200,000 × 50% - 100,000 = 0 (잔액 0이라 제외)
        UUID fullLimitId = UUID.randomUUID();
        UUID exhaustedId = UUID.randomUUID();
        UUID fullLimitItemId = UUID.randomUUID();
        UUID exhaustedItemId = UUID.randomUUID();
        BillingCandidate fullLimit = candidate(projectId, new BigDecimal("100.00"));
        BillingCandidate exhausted = candidate(projectId, new BigDecimal("50.00"));
        when(fullLimit.getBillingCandidateId()).thenReturn(fullLimitId);
        when(exhausted.getBillingCandidateId()).thenReturn(exhaustedId);
        when(fullLimit.getAgreementItemId()).thenReturn(fullLimitItemId);
        when(exhausted.getAgreementItemId()).thenReturn(exhaustedItemId);
        when(candidates.findByProjectIdInAndEligibilityStatus(List.of(projectId), BillingEligibilityStatus.ELIGIBLE))
                .thenReturn(List.of(fullLimit, exhausted));
        when(agreements.getAgreementItem(fullLimitItemId))
                .thenReturn(item(fullLimitItemId, projectId, new BigDecimal("100000.00"), "KRW"));
        when(agreements.getAgreementItem(exhaustedItemId))
                .thenReturn(item(exhaustedItemId, projectId, new BigDecimal("200000.00"), "KRW"));
        when(invoiceItems.sumIssuedByCandidateId(fullLimitId)).thenReturn(new BigDecimal("40000.00"));
        when(invoiceItems.sumIssuedByCandidateId(exhaustedId)).thenReturn(new BigDecimal("100000.00"));

        var result = facade.getProjectUnbilledSummary(projectId);

        assertEquals(1, result.size());
        assertEquals("KRW", result.get(0).currency());
        assertEquals(new BigDecimal("60000.00"), result.get(0).amount());
        assertEquals(1L, result.get(0).billableCount());
    }

    @Test
    void 프로젝트_미청구는_통화가_다르면_나누고_후보가_없으면_비어있다() {
        var executions = mock(ExecutionRepository.class);
        var candidates = mock(BillingCandidateRepository.class);
        var invoiceItems = mock(InvoiceItemRepository.class);
        var agreements = mock(AgreementFacade.class);
        var facade = new BillingFacade(executions, candidates, invoiceItems, agreements);
        UUID projectId = UUID.randomUUID();
        UUID emptyProjectId = UUID.randomUUID();

        UUID krwId = UUID.randomUUID();
        UUID usdId = UUID.randomUUID();
        UUID krwItemId = UUID.randomUUID();
        UUID usdItemId = UUID.randomUUID();
        BillingCandidate krw = candidate(projectId, new BigDecimal("100.00"));
        BillingCandidate usd = candidate(projectId, new BigDecimal("100.00"));
        when(krw.getBillingCandidateId()).thenReturn(krwId);
        when(usd.getBillingCandidateId()).thenReturn(usdId);
        when(krw.getAgreementItemId()).thenReturn(krwItemId);
        when(usd.getAgreementItemId()).thenReturn(usdItemId);
        when(candidates.findByProjectIdInAndEligibilityStatus(List.of(projectId), BillingEligibilityStatus.ELIGIBLE))
                .thenReturn(List.of(usd, krw));
        when(agreements.getAgreementItem(krwItemId))
                .thenReturn(item(krwItemId, projectId, new BigDecimal("10000.00"), "KRW"));
        when(agreements.getAgreementItem(usdItemId))
                .thenReturn(item(usdItemId, projectId, new BigDecimal("300.00"), "USD"));
        when(invoiceItems.sumIssuedByCandidateId(krwId)).thenReturn(BigDecimal.ZERO);
        when(invoiceItems.sumIssuedByCandidateId(usdId)).thenReturn(BigDecimal.ZERO);

        var result = facade.getProjectUnbilledSummary(projectId);

        assertEquals(List.of("KRW", "USD"), result.stream().map(summary -> summary.currency()).toList());
        assertEquals(new BigDecimal("10000.00"), result.get(0).amount());
        assertEquals(new BigDecimal("300.00"), result.get(1).amount());
        assertEquals(List.of(), facade.getProjectUnbilledSummary(emptyProjectId));
        assertEquals(Map.of(), facade.getProjectUnbilledSummaries(List.of()));
    }

    @Test
    void 여러_프로젝트_미청구는_후보_조회_한번으로_프로젝트별로_나눈다() {
        var executions = mock(ExecutionRepository.class);
        var candidates = mock(BillingCandidateRepository.class);
        var invoiceItems = mock(InvoiceItemRepository.class);
        var agreements = mock(AgreementFacade.class);
        var facade = new BillingFacade(executions, candidates, invoiceItems, agreements);
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        UUID empty = UUID.randomUUID();
        UUID firstItemId = UUID.randomUUID();
        UUID secondItemId = UUID.randomUUID();
        UUID firstCandidateId = UUID.randomUUID();
        UUID secondCandidateId = UUID.randomUUID();
        BillingCandidate firstCandidate = candidate(first, new BigDecimal("100.00"));
        BillingCandidate secondCandidate = candidate(second, new BigDecimal("100.00"));
        when(firstCandidate.getBillingCandidateId()).thenReturn(firstCandidateId);
        when(secondCandidate.getBillingCandidateId()).thenReturn(secondCandidateId);
        when(firstCandidate.getAgreementItemId()).thenReturn(firstItemId);
        when(secondCandidate.getAgreementItemId()).thenReturn(secondItemId);
        when(candidates.findByProjectIdInAndEligibilityStatus(List.of(first, second, empty),
                BillingEligibilityStatus.ELIGIBLE)).thenReturn(List.of(firstCandidate, secondCandidate));
        when(agreements.getAgreementItem(firstItemId))
                .thenReturn(item(firstItemId, first, new BigDecimal("1000.00"), "KRW"));
        when(agreements.getAgreementItem(secondItemId))
                .thenReturn(item(secondItemId, second, new BigDecimal("50.00"), "USD"));
        when(invoiceItems.sumIssuedByCandidateId(firstCandidateId)).thenReturn(new BigDecimal("250.00"));
        when(invoiceItems.sumIssuedByCandidateId(secondCandidateId)).thenReturn(BigDecimal.ZERO);

        var result = facade.getProjectUnbilledSummaries(List.of(first, second, empty));

        assertEquals(List.of(new ProjectUnbilledSummary("KRW", new BigDecimal("750.00"), 1L)), result.get(first));
        assertEquals(List.of(new ProjectUnbilledSummary("USD", new BigDecimal("50.00"), 1L)), result.get(second));
        assertEquals(List.of(), result.get(empty));
        verify(candidates, times(1))
                .findByProjectIdInAndEligibilityStatus(anyList(), eq(BillingEligibilityStatus.ELIGIBLE));
    }

    /** 테스트용 청구 후보. id/합의 항목 id는 테스트에서 정해 스텁에 쓴다 */
    private BillingCandidate candidate(UUID projectId, BigDecimal ratio) {
        BillingCandidate candidate = mock(BillingCandidate.class);
        when(candidate.getProjectId()).thenReturn(projectId);
        when(candidate.getBillingRatio()).thenReturn(ratio);
        return candidate;
    }

    private AgreementItemView item(UUID agreementItemId, UUID projectId, BigDecimal agreedAmount, String currency) {
        return new AgreementItemView(agreementItemId, UUID.randomUUID(), UUID.randomUUID(),
                projectId, agreedAmount, currency, ChargeType.PAID,
                CommercialDecision.PAID, true, true, OffsetDateTime.now());
    }
}
