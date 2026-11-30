package com.weave.project.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.weave.project.entity.DocumentReview;
import com.weave.project.repository.DocumentReviewRepository;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** G-17 소유권 조회를 A(문서 검토) 저장소로 확인한다. */
class DocumentReviewAiAnalysisSubjectResolverTest {

    private final DocumentReviewRepository documentReviewRepository = mock(DocumentReviewRepository.class);
    private final DocumentReviewAiAnalysisSubjectResolver resolver =
            new DocumentReviewAiAnalysisSubjectResolver(documentReviewRepository);

    @Test
    void onlyDocumentReviewTypeIsSupported() {
        assertTrue(resolver.supports("DOC_REVIEW"));
        assertTrue(resolver.supports("doc_review"));
        assertFalse(resolver.supports("SCOPE"));
        assertFalse(resolver.supports(null));
    }

    @Test
    void resolvesProjectFromDocumentReview() {
        UUID reviewId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        DocumentReview review = mock(DocumentReview.class);
        when(review.getProjectId()).thenReturn(projectId);
        when(documentReviewRepository.findById(reviewId)).thenReturn(Optional.of(review));

        assertEquals(projectId, resolver.resolveProjectId(reviewId));
    }

    @Test
    void missingDocumentReviewYieldsNullProject() {
        UUID reviewId = UUID.randomUUID();
        when(documentReviewRepository.findById(reviewId)).thenReturn(Optional.empty());

        assertNull(resolver.resolveProjectId(reviewId));
    }
}
