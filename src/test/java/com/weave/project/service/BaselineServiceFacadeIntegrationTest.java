package com.weave.project.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.weave.changerequest.facade.ChangeRequestFacade;
import com.weave.global.auth.CompanyRole;
import com.weave.global.auth.CurrentMember;
import com.weave.project.dto.BaselineCreateRequest;
import com.weave.project.dto.BaselineCreateResponse;
import com.weave.project.entity.Baseline;
import com.weave.project.entity.Document;
import com.weave.project.entity.DocumentVersion;
import com.weave.project.entity.Project;
import com.weave.project.repository.BaselineDocumentRepository;
import com.weave.project.repository.BaselineRepository;
import com.weave.project.repository.DocumentRepository;
import com.weave.project.repository.DocumentVersionRepository;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class BaselineServiceFacadeIntegrationTest {

    @Test
    void returnsOpenChangeRequestsBoundToThePreviousBaselineAsReanalysisTargets() {
        BaselineRepository baselines = mock(BaselineRepository.class);
        DocumentVersionRepository documentVersions = mock(DocumentVersionRepository.class);
        ProjectAccessChecker accessChecker = mock(ProjectAccessChecker.class);
        ChangeRequestFacade changeRequests = mock(ChangeRequestFacade.class);
        BaselineService service = new BaselineService(baselines, mock(BaselineDocumentRepository.class),
                mock(DocumentRepository.class), documentVersions, accessChecker, changeRequests);
        UUID projectId = UUID.randomUUID();
        UUID memberId = UUID.randomUUID();
        Project project = mock(Project.class);
        CurrentMember member = new CurrentMember(UUID.randomUUID(), memberId, CompanyRole.PM);
        UUID oldBaselineId = UUID.randomUUID();
        Baseline previous = mock(Baseline.class);
        when(previous.getBaselineId()).thenReturn(oldBaselineId);
        when(baselines.findFirstByProjectAndBaselineStatus(eq(project), any())).thenReturn(Optional.of(previous));
        when(baselines.findMaxVersionNo(project)).thenReturn(1);

        UUID versionId = UUID.randomUUID();
        DocumentVersion version = mock(DocumentVersion.class);
        Document document = mock(Document.class);
        when(version.getDocumentVersionId()).thenReturn(versionId);
        when(version.getDocument()).thenReturn(document);
        when(version.isApproved()).thenReturn(true);
        when(version.isProcessingReady()).thenReturn(true);
        when(document.getDocumentId()).thenReturn(UUID.randomUUID());
        when(documentVersions.findAllInProject(List.of(versionId), project)).thenReturn(List.of(version));

        UUID newBaselineId = UUID.randomUUID();
        Baseline created = mock(Baseline.class);
        when(created.getBaselineId()).thenReturn(newBaselineId);
        when(created.getBaselineVersionNo()).thenReturn(2);
        when(baselines.save(any(Baseline.class))).thenReturn(created);
        when(changeRequests.countReanalysisTargets(oldBaselineId)).thenReturn(3L);
        when(accessChecker.getProjectAsPmForUpdate(projectId, member)).thenReturn(project);

        BaselineCreateResponse response = service.create(projectId, member,
                new BaselineCreateRequest(List.of(versionId), LocalDate.of(2026, 1, 1), "계약 변경", null));

        assertEquals(newBaselineId, response.baselineId());
        assertEquals(oldBaselineId, response.previousBaselineId());
        assertEquals(3, response.reanalysisTargetCount());
        verify(changeRequests).countReanalysisTargets(oldBaselineId);
    }
}
