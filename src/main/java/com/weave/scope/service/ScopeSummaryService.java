package com.weave.scope.service;

import com.weave.changerequest.dto.CurrentReviewItems;
import com.weave.changerequest.facade.ChangeRequestFacade;
import com.weave.common.facade.CommonFacade;
import com.weave.global.exception.BusinessException;
import com.weave.global.exception.GlobalErrorCode;
import com.weave.scope.dto.ScopeStatus;
import com.weave.scope.dto.ScopeSummary;
import com.weave.scope.dto.ScopeSummaryQuery;
import com.weave.scope.dto.ScopeSummaryResponse;
import com.weave.scope.entity.PmJudgment;
import com.weave.scope.repository.PmJudgmentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * C-11: CR 범위 요약 조회, 다른 파트용 여러 CR 범위 요약 (ScopeFacade.summarize)
 *
 * B의 현재 검토 버전·요청 항목과 G의 프로젝트 접근 권한을 Facade로 확인한다.
 * AI 결과는 결과 스키마가 확정될 때까지 응답에 채우지 않는다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ScopeSummaryService {

    private final PmJudgmentRepository pmJudgmentRepository;
    private final CommonFacade commonFacade;
    private final ChangeRequestFacade changeRequestFacade;

    public ScopeSummaryResponse summarize(UUID projectId, UUID changeRequestId, UUID actorMemberId) {
        commonFacade.assertProjectAccess(actorMemberId, projectId);
        CurrentReviewItems current = changeRequestFacade.getCurrentReviewItems(changeRequestId);
        if (!projectId.equals(current.projectId())) {
            throw new BusinessException(GlobalErrorCode.NOT_FOUND, "변경 요청을 찾을 수 없습니다.");
        }

        // 결과 JSON 스키마(assessments의 항목 ID·label)가 공용 계약으로 확정되면 AI 집계를 연결한다.
        ScopeSummaryResponse.AiSummary ai = null;

        return new ScopeSummaryResponse(
                changeRequestId,
                current.reviewVersionId(),
                current.requestItemIds().size(),
                summarizePm(current.requestItemIds()),
                ai
        );
    }

    // 여러 CR 범위 요약 (B CR 목록 화면용). 항목 ID는 B가 넘긴 값을 그대로 쓰고, 판단은 모든 CR의 항목을 한 번에 조회한다
    public Map<UUID, ScopeSummary> summarizeAll(List<ScopeSummaryQuery> queries) {
        // 입력 오류는 호출 측(다른 파트 코드) 버그라 API 오류 코드가 아니라 IllegalArgumentException으로 막는다
        if (queries == null) {
            throw new IllegalArgumentException("queries가 null입니다");
        }
        Set<UUID> changeRequestIds = new HashSet<>();
        Set<UUID> allItemIds = new HashSet<>();
        for (ScopeSummaryQuery query : queries) {
            if (query == null || query.changeRequestId() == null || query.requestItemIds() == null) {
                throw new IllegalArgumentException("CR ID와 요청 항목 ID 목록은 null일 수 없습니다");
            }
            if (!changeRequestIds.add(query.changeRequestId())) {
                throw new IllegalArgumentException("같은 CR ID가 중복되었습니다: " + query.changeRequestId());
            }
            allItemIds.addAll(query.requestItemIds());
        }

        Map<UUID, ScopeStatus> latestStatus = findLatestStatus(allItemIds);

        // TODO(G): 검토 버전별 가장 최근 분석(상태·결과)을 한 번에 조회해 AI 집계·분석 상태를 채운다. 없으면 null
        Map<UUID, ScopeSummary> summaries = new LinkedHashMap<>();
        for (ScopeSummaryQuery query : queries) {
            summaries.put(query.changeRequestId(), new ScopeSummary(
                    query.changeRequestId(),
                    query.reviewVersionId(),
                    query.requestItemIds().size(),
                    countPm(query.requestItemIds(), latestStatus),
                    null,
                    null
            ));
        }
        return summaries;
    }

    // 요청 항목 ID 목록 → PM 집계. C-11과 다른 파트용 요약(summarizeAll)이 함께 쓴다
    public ScopeSummaryResponse.PmSummary summarizePm(List<UUID> requestItemIds) {
        return countPm(requestItemIds, findLatestStatus(requestItemIds));
    }

    // 항목 ID → 가장 최근 판단 값. 판단이 없는 항목은 없다
    private Map<UUID, ScopeStatus> findLatestStatus(Collection<UUID> requestItemIds) {
        if (requestItemIds.isEmpty()) {
            return Map.of();
        }
        return pmJudgmentRepository.findLatestByRequestItemIds(requestItemIds).stream()
                .collect(Collectors.toMap(PmJudgment::getRequestItemId, PmJudgment::getScopeStatus));
    }

    private ScopeSummaryResponse.PmSummary countPm(List<UUID> requestItemIds, Map<UUID, ScopeStatus> latestStatus) {
        Map<ScopeStatus, Long> countByStatus = requestItemIds.stream()
                .map(latestStatus::get)
                .filter(status -> status != null)
                .collect(Collectors.groupingBy(status -> status, Collectors.counting()));

        int inScope = count(countByStatus, ScopeStatus.IN_SCOPE);
        int outOfScope = count(countByStatus, ScopeStatus.OUT_OF_SCOPE);
        int unclear = count(countByStatus, ScopeStatus.UNCLEAR);
        int judgedItems = inScope + outOfScope + unclear;

        return new ScopeSummaryResponse.PmSummary(
                judgedItems,
                inScope,
                outOfScope,
                unclear,
                requestItemIds.size() - judgedItems
        );
    }

    private int count(Map<ScopeStatus, Long> countByStatus, ScopeStatus status) {
        return countByStatus.getOrDefault(status, 0L).intValue();
    }
}
