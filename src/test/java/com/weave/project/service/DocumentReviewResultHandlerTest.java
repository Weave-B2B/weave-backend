package com.weave.project.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.weave.global.exception.BusinessException;
import com.weave.project.entity.DocumentReview;
import com.weave.project.entity.DocumentReviewFinding;
import com.weave.project.entity.enums.DocumentReviewStatus;
import com.weave.project.repository.DocumentReviewFindingRepository;
import com.weave.project.repository.DocumentReviewRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class DocumentReviewResultHandlerTest {

    private final DocumentReviewRepository reviewRepository = mock(DocumentReviewRepository.class);
    private final DocumentReviewFindingRepository findingRepository = mock(DocumentReviewFindingRepository.class);
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-27T03:00:00Z"), ZoneOffset.UTC);
    private final DocumentReviewResultHandler handler =
            new DocumentReviewResultHandler(reviewRepository, findingRepository, objectMapper, clock);
    private final UUID versionId = UUID.randomUUID();
    private DocumentReview review;

    @BeforeEach
    void setUp() {
        review = DocumentReview.queued(UUID.randomUUID(), "k", "[{\"documentVersionId\":\"" + versionId + "\"}]",
                LocalDate.of(2026, 11, 1), 3, UUID.randomUUID(), OffsetDateTime.now(clock));
        when(reviewRepository.findById(review.getDocumentReviewId())).thenReturn(Optional.of(review));
    }

    private String key(String item) {
        return versionId + "@v1#" + item;
    }

    @Test
    @SuppressWarnings("unchecked")
    void 결과를_후보로_저장하고_검토를_완료한다() throws Exception {
        String output = """
                {"findings":[
                  {"type":"CHANGE","items":["%s"],"title":"검수 기간 변경","explanation":"7일→14일","confidence":"high","change":"modified"},
                  {"type":"UNCHECKED","items":[],"title":"추출 실패 문서","source":"system"}],
                 "unchecked":[{"document_id":"x"}],"coverage":{"checked":10,"total":10}}
                """.formatted(key("i1"));

        handler.onCompleted(UUID.randomUUID(), review.getDocumentReviewId(), objectMapper.readTree(output));

        ArgumentCaptor<List<DocumentReviewFinding>> rows = ArgumentCaptor.forClass(List.class);
        verify(findingRepository).saveAll(rows.capture());
        assertThat(rows.getValue()).extracting(DocumentReviewFinding::getFindingType).containsExactly("CHANGE", "UNCHECKED");
        assertThat(rows.getValue()).extracting(DocumentReviewFinding::getFindingNo).containsExactly(1, 2);
        assertThat(rows.getValue().get(1).getFindingSource()).isEqualTo("system");
        assertThat(review.getReviewStatus()).isEqualTo(DocumentReviewStatus.COMPLETED);
        assertThat(review.getCoverage()).contains("\"checked\":10");
    }

    @Test
    void 대상이_아닌_항목_키나_모르는_종류는_거부한다() throws Exception {
        String otherKey = UUID.randomUUID() + "@v1#i1";
        assertThatThrownBy(() -> handler.onCompleted(UUID.randomUUID(), review.getDocumentReviewId(), objectMapper.readTree(
                "{\"findings\":[{\"type\":\"CHANGE\",\"items\":[\"" + otherKey + "\"],\"title\":\"t\"}]}")))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> handler.onCompleted(UUID.randomUUID(), review.getDocumentReviewId(), objectMapper.readTree(
                "{\"findings\":[{\"type\":\"GUESS\",\"items\":[\"" + key("i1") + "\"],\"title\":\"t\"}]}")))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> handler.onCompleted(UUID.randomUUID(), review.getDocumentReviewId(), objectMapper.readTree(
                "{\"findings\":[{\"type\":\"MISSING\",\"items\":[],\"title\":\"t\"}]}")))
                .isInstanceOf(BusinessException.class);
        verify(findingRepository, never()).saveAll(anyList());
        assertThat(review.getReviewStatus()).isEqualTo(DocumentReviewStatus.QUEUED);
    }

    @Test
    void 같은_결과가_다시_오면_저장하지_않는다() throws Exception {
        when(findingRepository.existsByDocumentReviewId(review.getDocumentReviewId())).thenReturn(true);
        handler.onCompleted(UUID.randomUUID(), review.getDocumentReviewId(), objectMapper.readTree("{\"findings\":[]}"));
        verify(findingRepository, never()).saveAll(anyList());
    }

    @Test
    void 실패하면_검토를_실패로_남긴다() {
        UUID analysisId = UUID.randomUUID();
        when(reviewRepository.findByAiAnalysisId(analysisId)).thenReturn(Optional.of(review));
        handler.onFailed(analysisId, "OUTPUT_INVALID", false);
        assertThat(review.getReviewStatus()).isEqualTo(DocumentReviewStatus.FAILED);
        assertThat(review.getErrorCode()).isEqualTo("OUTPUT_INVALID");
    }
}
