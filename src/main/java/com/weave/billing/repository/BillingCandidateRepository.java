package com.weave.billing.repository;

import com.weave.billing.entity.BillingCandidate;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;
import java.util.Optional;
import java.util.List;
import com.weave.billing.domain.BillingEligibilityStatus;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;

public interface BillingCandidateRepository extends JpaRepository<BillingCandidate, UUID> {
    Optional<BillingCandidate> findByAgreementItemId(UUID agreementItemId);
    List<BillingCandidate> findByProjectIdAndEligibilityStatus(UUID projectId, BillingEligibilityStatus status);
    /** A-03 요약 카드: 여러 프로젝트의 청구 후보를 한 번에 읽는다 (프로젝트 수만큼 쿼리가 늘지 않게) */
    List<BillingCandidate> findByProjectIdInAndEligibilityStatus(List<UUID> projectIds, BillingEligibilityStatus status);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    List<BillingCandidate> findWithLockByBillingCandidateIdIn(List<UUID> ids);
}
