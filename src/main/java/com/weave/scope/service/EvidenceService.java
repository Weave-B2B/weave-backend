package com.weave.scope.service;

import com.weave.changerequest.dto.RequestItemContext;
import com.weave.changerequest.facade.ChangeRequestFacade;
import com.weave.common.dto.AuditRecord;
import com.weave.common.facade.CommonFacade;
import com.weave.global.exception.BusinessException;
import com.weave.global.exception.GlobalErrorCode;
import com.weave.project.dto.ChunkView;
import com.weave.project.dto.ProjectMembershipContext;
import com.weave.project.facade.ProjectFacade;
import com.weave.scope.dto.CreateEvidenceRequest;
import com.weave.scope.dto.EvidenceDetailResponse;
import com.weave.scope.dto.EvidenceExclusionResponse;
import com.weave.scope.dto.EvidenceResponse;
import com.weave.scope.dto.ExcludeEvidenceRequest;
import com.weave.scope.entity.ItemEvidence;
import com.weave.scope.exception.ScopeErrorCode;
import com.weave.scope.repository.ItemEvidenceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;

/**
 * C-05: 근거 인용 상세 조회, C-07: 근거 수동 추가, C-08: 근거 제외
 *
 * G의 프로젝트 접근·감사, B의 요청 항목, A의 문서 청크 검증을 facade로 수행한다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class EvidenceService {

    private final ItemEvidenceRepository itemEvidenceRepository;
    private final CommonFacade commonFacade;
    private final ChangeRequestFacade changeRequestFacade;
    private final ProjectFacade projectFacade;

    // 제외된 근거도 조회한다 (판단 이력에서 당시 근거를 확인할 수 있어야 하므로)
    public EvidenceDetailResponse findDetail(UUID projectId, UUID evidenceId, UUID actorMemberId) {
        commonFacade.assertProjectAccess(actorMemberId, projectId);
        return findDetailInProject(projectId, evidenceId);
    }

    /** Internal/read-model compatibility entry point. HTTP endpoints must use the actor-aware overload. */
    public EvidenceDetailResponse findDetail(UUID projectId, UUID evidenceId) {
        return findDetailInProject(projectId, evidenceId);
    }

    private EvidenceDetailResponse findDetailInProject(UUID projectId, UUID evidenceId) {
        ItemEvidence evidence = itemEvidenceRepository.findById(evidenceId)
                .orElseThrow(() -> new BusinessException(ScopeErrorCode.EVIDENCE_NOT_FOUND));
        assertItemInProject(evidence.getRequestItemId(), projectId);

        ChunkView chunk = projectFacade.getChunks(java.util.List.of(evidence.getDocumentChunkId()))
                .get(evidence.getDocumentChunkId());
        EvidenceDetailResponse.Source source = chunk == null ? null : new EvidenceDetailResponse.Source(
                chunk.documentChunkId(), chunk.documentId(), chunk.documentTitle(), chunk.documentType(),
                chunk.documentVersionId(), chunk.documentVersionNo(), chunk.pageNumber(), chunk.paragraphRef(),
                chunk.startOffset(), chunk.endOffset());

        return new EvidenceDetailResponse(
                evidence.getItemEvidenceId(),
                evidence.getRequestItemId(),
                evidence.getQuote(),
                evidence.getEvidenceOrigin(),
                evidence.getAiAnalysisId(),
                evidence.getConflictType(),
                evidence.getLocationVerified(),
                evidence.getCreatedBy(),
                evidence.getCreatedAt(),
                evidence.getExcludedAt() != null,
                evidence.getExcludedAt(),
                evidence.getExcludedBy(),
                evidence.getExclusionReason(),
                source
        );
    }

    @Transactional
    public EvidenceResponse create(
            UUID projectId,
            UUID requestItemId,
            UUID actorMemberId,
            CreateEvidenceRequest request
    ) {
        commonFacade.assertProjectAccess(actorMemberId, projectId);
        RequestItemContext itemContext = assertMutableItemInProject(requestItemId, projectId);
        ChunkView chunk = projectFacade.getChunks(java.util.List.of(request.documentChunkId()))
                .get(request.documentChunkId());
        if (chunk == null) throw new BusinessException(GlobalErrorCode.NOT_FOUND, "문서 청크를 찾을 수 없습니다.");
        if (!chunk.baselineIds().contains(itemContext.baselineId())) {
            throw new BusinessException(ScopeErrorCode.CHUNK_NOT_IN_BASELINE);
        }
        if (!normalizeQuote(chunk.chunkText()).contains(normalizeQuote(request.quote()))) {
            throw new BusinessException(ScopeErrorCode.QUOTE_NOT_IN_CHUNK);
        }
        boolean locationVerified = true;

        // DB UNIQUE는 ai_analysis_id가 NULL인 수동 근거의 중복을 막지 못해 코드에서 확인한다
        if (itemEvidenceRepository.existsByRequestItemIdAndDocumentChunkIdAndExcludedAtIsNull(
                requestItemId, request.documentChunkId())) {
            throw new BusinessException(ScopeErrorCode.EVIDENCE_DUPLICATE);
        }

        ItemEvidence evidence = itemEvidenceRepository.save(ItemEvidence.createManual(
                requestItemId,
                request.documentChunkId(),
                request.quote(),
                request.conflictType(),
                locationVerified,
                actorMemberId,
                OffsetDateTime.now(ZoneOffset.UTC)
        ));

        commonFacade.recordAudit(new AuditRecord(companyId(projectId), projectId, "ITEM_EVIDENCE",
                evidence.getItemEvidenceId(), "CREATE", actorMemberId, Map.of(),
                Map.of("requestItemId", requestItemId.toString(), "documentChunkId", request.documentChunkId().toString(),
                        "locationVerified", true), null, evidence.getCreatedAt()));

        return new EvidenceResponse(
                evidence.getItemEvidenceId(),
                evidence.getRequestItemId(),
                evidence.getDocumentChunkId(),
                evidence.getQuote(),
                evidence.getEvidenceOrigin(),
                evidence.getConflictType(),
                evidence.getLocationVerified(),
                evidence.getCreatedBy(),
                evidence.getCreatedAt()
        );
    }

    @Transactional
    public EvidenceExclusionResponse exclude(
            UUID projectId,
            UUID evidenceId,
            UUID actorMemberId,
            ExcludeEvidenceRequest request
    ) {
        ItemEvidence evidence = itemEvidenceRepository.findById(evidenceId)
                .orElseThrow(() -> new BusinessException(ScopeErrorCode.EVIDENCE_NOT_FOUND));

        commonFacade.assertProjectAccess(actorMemberId, projectId);
        assertMutableItemInProject(evidence.getRequestItemId(), projectId);

        // 이미 제외된 근거면 ScopeErrorCode.EVIDENCE_ALREADY_EXCLUDED. 변경은 트랜잭션 종료 시 반영된다
        evidence.exclude(request.exclusionReason(), actorMemberId, OffsetDateTime.now(ZoneOffset.UTC));

        commonFacade.recordAudit(new AuditRecord(companyId(projectId), projectId, "ITEM_EVIDENCE",
                evidence.getItemEvidenceId(), "STATUS_CHANGE", actorMemberId,
                Map.of("excluded", false), Map.of("excluded", true), request.exclusionReason(), evidence.getExcludedAt()));

        return new EvidenceExclusionResponse(
                evidence.getItemEvidenceId(),
                evidence.getRequestItemId(),
                evidence.getExclusionReason(),
                evidence.getExcludedBy(),
                evidence.getExcludedAt()
        );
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
                .orElseThrow(() -> new BusinessException(GlobalErrorCode.NOT_FOUND, "프로젝트를 찾을 수 없습니다."));
    }

    private String normalizeQuote(String value) {
        return value == null ? "" : value.replaceAll("\\s+", "");
    }
}
