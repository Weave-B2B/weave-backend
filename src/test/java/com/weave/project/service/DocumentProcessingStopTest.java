package com.weave.project.service;

import com.weave.project.entity.Document;
import com.weave.project.entity.DocumentVersion;
import com.weave.project.entity.FileObject;
import com.weave.project.entity.Project;
import com.weave.project.entity.enums.ContractType;
import com.weave.project.entity.enums.DocumentApprovalStatus;
import com.weave.project.entity.enums.DocumentType;
import com.weave.project.entity.enums.ProcessingStatus;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class DocumentProcessingStopTest {

    private final UUID memberId = UUID.randomUUID();

    private DocumentVersion pendingVersion() {
        Project project = Project.create(UUID.randomUUID(), "모노마켓", "모노마켓 구축", ContractType.FIXED_PRICE, null, null,
                "KRW", memberId);
        Document document = Document.create(project, "요구사항 정의서", DocumentType.FUNCTIONAL_SPEC, "FSP-001", memberId);
        return DocumentVersion.create(document, mock(FileObject.class), 1, DocumentApprovalStatus.DRAFT, null, memberId);
    }

    @Test
    void 대기_중인_색인을_중단하면_다시_색인할_수_있는_실패가_되고_이전_요청_결과는_무시된다() {
        DocumentVersion version = pendingVersion();
        UUID previousRequestId = version.getExtractionRequestId();
        assertTrue(version.isProcessingPending());
        assertFalse(version.isRetryable());

        version.stopProcessing();

        assertEquals(ProcessingStatus.FAILED, version.getExtractionStatus());
        assertEquals(DocumentVersion.STOPPED_ERROR_CODE, version.getExtractionErrorCode());
        assertTrue(version.isRetryable());
        assertFalse(version.isLatestRequest(previousRequestId));
    }
}
