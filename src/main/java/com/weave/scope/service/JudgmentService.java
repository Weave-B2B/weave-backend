package com.weave.scope.service;

import com.weave.changerequest.dto.ReviewItemsResponse;
import com.weave.changerequest.dto.RequestItemContext;
import com.weave.changerequest.facade.ChangeRequestFacade;
import com.weave.common.dto.AuditRecord;
import com.weave.common.facade.CommonFacade;
import com.weave.global.exception.BusinessException;
import com.weave.project.dto.ProjectMembershipContext;
import com.weave.project.facade.ProjectFacade;
import com.weave.scope.dto.ConfirmedJudgmentView;
import com.weave.scope.dto.CreateJudgmentRequest;
import com.weave.scope.dto.JudgmentHistoryResponse;
import com.weave.scope.dto.JudgmentResponse;
import com.weave.scope.entity.ItemEvidence;
import com.weave.scope.entity.JudgmentEvidence;
import com.weave.scope.entity.PmJudgment;
import com.weave.scope.exception.ScopeErrorCode;
import com.weave.scope.repository.ItemEvidenceRepository;
import com.weave.scope.repository.JudgmentEvidenceRepository;
import com.weave.scope.repository.PmJudgmentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * C-09: 범위 판단 확정, C-10: 범위 판단 이력 조회, ScopeFacade.getConfirmedJudgments: 검토 버전의 항목별 현재 판단 (E)
 *
 * G의 프로젝트 접근·감사와 B의 요청 항목 검증을 facade로 수행한다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class JudgmentService {

    private final PmJudgmentRepository pmJudgmentRepository;
    private final JudgmentEvidenceRepository judgmentEvidenceRepository;
    private final ItemEvidenceRepository itemEvidenceRepository;
    private final ChangeRequestFacade changeRequestFacade;
    private final CommonFacade commonFacade;
    private final ProjectFacade projectFacade;

    @Transactional
    public JudgmentResponse create(
            UUID projectId,
            UUID requestItemId,
            UUID actorMemberId,
            CreateJudgmentRequest request
    ) {
        commonFacade.assertProjectAccess(actorMemberId, projectId);
        assertMutableItemInProject(requestItemId, projectId);

        List<UUID> evidenceIds = request.evidenceIds() == null ? List.of() : request.evidenceIds();
        if (new HashSet<>(evidenceIds).size() != evidenceIds.size()) {
            throw new BusinessException(ScopeErrorCode.EVIDENCE_IDS_DUPLICATED);
        }

        List<ItemEvidence> evidences = findSelectableEvidences(requestItemId, evidenceIds);
        PmJudgment previous = pmJudgmentRepository
                .findByRequestItemIdOrderByJudgedAtDescPmJudgmentIdDesc(requestItemId)
                .stream()
                .findFirst()
                .orElse(null);

        PmJudgment judgment = pmJudgmentRepository.save(PmJudgment.create(
                requestItemId,
                actorMemberId,
                request.scopeStatus(),
                request.judgmentReason(),
                OffsetDateTime.now(ZoneOffset.UTC)
        ));

        judgmentEvidenceRepository.saveAll(evidences.stream()
                .map(evidence -> JudgmentEvidence.create(judgment, evidence))
                .toList());

        commonFacade.recordAudit(new AuditRecord(companyId(projectId), projectId, "PM_JUDGMENT",
                judgment.getPmJudgmentId(), "STATUS_CHANGE", actorMemberId,
                previous == null ? Map.of() : Map.of("scopeStatus", previous.getScopeStatus().name()),
                Map.of("requestItemId", requestItemId.toString(), "scopeStatus", judgment.getScopeStatus().name(),
                        "evidenceIds", evidenceIds.stream().map(UUID::toString).toList()),
                request.judgmentReason(), judgment.getJudgedAt()));

        return new JudgmentResponse(
                judgment.getPmJudgmentId(),
                judgment.getRequestItemId(),
                judgment.getScopeStatus(),
                judgment.getJudgmentReason(),
                judgment.getCompanyMemberId(),
                judgment.getJudgedAt(),
                evidenceIds
        );
    }

    public JudgmentHistoryResponse findHistory(UUID projectId, UUID requestItemId, UUID actorMemberId) {
        commonFacade.assertProjectAccess(actorMemberId, projectId);
        return findHistoryInProject(projectId, requestItemId);
    }

    /** Internal/read-model compatibility entry point. HTTP endpoints must use the actor-aware overload. */
    public JudgmentHistoryResponse findHistory(UUID projectId, UUID requestItemId) {
        return findHistoryInProject(projectId, requestItemId);
    }

    private JudgmentHistoryResponse findHistoryInProject(UUID projectId, UUID requestItemId) {
        assertItemInProject(requestItemId, projectId);

        List<PmJudgment> judgments = pmJudgmentRepository.findByRequestItemIdOrderByJudgedAtDescPmJudgmentIdDesc(requestItemId);
        if (judgments.isEmpty()) {
            return new JudgmentHistoryResponse(requestItemId, List.of());
        }

        Map<UUID, List<JudgmentHistoryResponse.Evidence>> evidencesByJudgment = judgmentEvidenceRepository
                .findAllWithEvidenceByPmJudgmentIds(judgments.stream().map(PmJudgment::getPmJudgmentId).toList())
                .stream()
                .collect(Collectors.groupingBy(
                        link -> link.getPmJudgment().getPmJudgmentId(),
                        Collectors.mapping(link -> toEvidence(link.getItemEvidence()), Collectors.toList())
                ));

        // 목록이 최신순이므로 판단 번호는 뒤에서부터 1
        List<JudgmentHistoryResponse.Judgment> history = new ArrayList<>();
        for (int i = 0; i < judgments.size(); i++) {
            PmJudgment judgment = judgments.get(i);
            history.add(new JudgmentHistoryResponse.Judgment(
                    judgment.getPmJudgmentId(),
                    judgments.size() - i,
                    judgment.getScopeStatus(),
                    judgment.getJudgmentReason(),
                    judgment.getCompanyMemberId(),
                    judgment.getJudgedAt(),
                    evidencesByJudgment.getOrDefault(judgment.getPmJudgmentId(), List.of())
            ));
        }

        return new JudgmentHistoryResponse(requestItemId, history);
    }

    public List<ConfirmedJudgmentView> getConfirmedJudgments(UUID reviewVersionId) {
        // 입력 오류는 호출 측(다른 파트 코드) 버그라 API 오류 코드가 아니라 IllegalArgumentException으로 막는다
        if (reviewVersionId == null) {
            throw new IllegalArgumentException("reviewVersionId가 null입니다");
        }

        // 없는 검토 버전이면 B가 BusinessException(NOT_FOUND)을 던진다
        List<ReviewItemsResponse.Item> items = changeRequestFacade.getReviewItems(reviewVersionId).items();
        if (items.isEmpty()) {
            return List.of();
        }

        Map<UUID, PmJudgment> latestByItem = pmJudgmentRepository
                .findLatestByRequestItemIds(items.stream().map(ReviewItemsResponse.Item::requestItemId).toList())
                .stream()
                .collect(Collectors.toMap(PmJudgment::getRequestItemId, Function.identity()));

        // TODO(G): 최근 완료 범위 분석의 assessments[].approved_change_ref를 approvedChangeRef에 넣는다 (E 확인은 결과 수신 때 끝남)
        return items.stream()
                .map(item -> {
                    PmJudgment judgment = latestByItem.get(item.requestItemId());
                    if (judgment == null) {
                        return new ConfirmedJudgmentView(
                                item.requestItemId(), item.stableItemKey(), null, null, null, null, null);
                    }
                    return new ConfirmedJudgmentView(
                            item.requestItemId(),
                            item.stableItemKey(),
                            judgment.getPmJudgmentId(),
                            judgment.getScopeStatus(),
                            judgment.getJudgmentReason(),
                            null,
                            judgment.getJudgedAt()
                    );
                })
                .toList();
    }

    private JudgmentHistoryResponse.Evidence toEvidence(ItemEvidence evidence) {
        return new JudgmentHistoryResponse.Evidence(
                evidence.getItemEvidenceId(),
                evidence.getDocumentChunkId(),
                evidence.getQuote(),
                evidence.getEvidenceOrigin(),
                evidence.getExcludedAt() != null,
                evidence.getExcludedAt(),
                evidence.getExcludedBy(),
                evidence.getExclusionReason()
        );
    }

    // 판단 근거로 고를 수 있는 근거만 통과: 존재 → 같은 요청 항목 → 제외되지 않음 순으로 검사
    private List<ItemEvidence> findSelectableEvidences(UUID requestItemId, List<UUID> evidenceIds) {
        if (evidenceIds.isEmpty()) {
            return List.of();
        }

        List<ItemEvidence> evidences = itemEvidenceRepository.findAllById(evidenceIds);
        if (evidences.size() != evidenceIds.size()) {
            throw new BusinessException(ScopeErrorCode.EVIDENCE_NOT_FOUND);
        }
        if (evidences.stream().anyMatch(evidence -> !requestItemId.equals(evidence.getRequestItemId()))) {
            throw new BusinessException(ScopeErrorCode.EVIDENCE_ITEM_MISMATCH);
        }
        if (evidences.stream().anyMatch(evidence -> evidence.getExcludedAt() != null)) {
            throw new BusinessException(ScopeErrorCode.EVIDENCE_EXCLUDED);
        }

        return evidences;
    }

    private RequestItemContext assertMutableItemInProject(UUID requestItemId, UUID projectId) {
        RequestItemContext context = assertItemInProject(requestItemId, projectId);
        if (context.frozen()) throw new BusinessException(ScopeErrorCode.REVIEW_VERSION_FROZEN);
        return context;
    }

    private RequestItemContext assertItemInProject(UUID requestItemId, UUID projectId) {
        RequestItemContext context = changeRequestFacade.getRequestItemContext(requestItemId);
        if (!projectId.equals(context.projectId())) throw new BusinessException(ScopeErrorCode.EVIDENCE_NOT_FOUND);
        return context;
    }

    private UUID companyId(UUID projectId) {
        return projectFacade.findMembershipContext(projectId)
                .map(ProjectMembershipContext::companyId)
                .orElseThrow(() -> new BusinessException(com.weave.global.exception.GlobalErrorCode.NOT_FOUND,
                        "프로젝트를 찾을 수 없습니다."));
    }
}
