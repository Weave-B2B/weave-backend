package com.weave.common.ai.service;

import com.weave.common.ai.dto.AiAnalysisView;
import com.weave.common.ai.entity.AiAnalysis;
import com.weave.common.ai.facade.AiAnalysisFacade;
import com.weave.common.ai.facade.AiAnalysisSubjectProjectResolver;
import com.weave.common.facade.CommonFacade;
import com.weave.global.exception.BusinessException;
import com.weave.global.exception.GlobalErrorCode;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * G-17: 로그인 사용자가 해당 AI 분석 대상 프로젝트를 볼 수 있을 때만 조회를 허용한다.
 * 권한 확인을 먼저 하고, 권한이 없거나 대상을 찾지 못하면 존재를 숨기기 위해 같은 404로 응답한다.
 */
@Service
@RequiredArgsConstructor
public class AiAnalysisQueryService {

    private final AiAnalysisFacade aiAnalysisFacade;
    private final CommonFacade commonFacade;
    private final List<AiAnalysisSubjectProjectResolver> subjectProjectResolvers;

    @Transactional(readOnly = true)
    public AiAnalysisView getAnalysisForCompanyMember(UUID aiAnalysisId, UUID companyMemberId) {
        if (companyMemberId == null) throw new BusinessException(GlobalErrorCode.UNAUTHORIZED);
        if (aiAnalysisId == null) throw new BusinessException(GlobalErrorCode.INVALID_INPUT, "aiAnalysisId는 필수입니다.");
        // 권한 확인 전에는 분석 결과·입력을 응답하지 않는다.
        AiAnalysisView analysis = aiAnalysisFacade.getAnalysis(aiAnalysisId);
        UUID projectId = resolveSubjectProjectId(analysis.analysisType(), analysis.reviewVersionId());
        commonFacade.assertAiAnalysisReadAccess(companyMemberId, projectId);
        return analysis;
    }

    /** 분석 대상 유형별로 소유 프로젝트를 확인한다. 알 수 없는 대상이면 null(권한 없음으로 처리). */
    private UUID resolveSubjectProjectId(String subjectType, UUID subjectId) {
        if (subjectType == null || subjectId == null) return null;
        return subjectProjectResolvers.stream()
                .filter(resolver -> resolver.supports(subjectType))
                .findFirst()
                .map(resolver -> resolver.resolveProjectId(subjectId))
                .orElse(null);
    }
}
