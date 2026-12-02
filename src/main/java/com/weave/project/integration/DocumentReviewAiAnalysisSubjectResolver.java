package com.weave.project.integration;

import com.weave.common.ai.facade.AiAnalysisSubjectProjectResolver;
import com.weave.project.repository.DocumentReviewRepository;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/**
 * A(문서 검토) 분석의 소유 프로젝트를 확인한다.
 * DOC_REVIEW 는 ai_analysis.review_version_id 칸에 document_review_id 를 담는다(V16
 * 주석).
 * G(common.ai)는 project의 entity/repository를 직접 쓰지 않는다.
 */
@Component
@Primary
@RequiredArgsConstructor
public class DocumentReviewAiAnalysisSubjectResolver implements AiAnalysisSubjectProjectResolver {

    private static final String DOCUMENT_REVIEW = "DOC_REVIEW";

    private final DocumentReviewRepository documentReviewRepository;

    @Override
    public boolean supports(String subjectType) {
        return subjectType != null && DOCUMENT_REVIEW.equalsIgnoreCase(subjectType.trim());
    }

    @Override
    public UUID resolveProjectId(UUID subjectId) {
        return documentReviewRepository.findById(subjectId)
                .map(review -> review.getProjectId())
                .orElse(null);
    }
}
