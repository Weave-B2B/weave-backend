package com.weave.project.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.weave.common.dto.ProjectRole;
import com.weave.common.facade.CommonFacade;
import com.weave.changerequest.facade.ChangeRequestFacade;
import com.weave.global.auth.CompanyRole;
import com.weave.global.auth.CurrentMember;
import com.weave.project.dto.ProjectCreateRequest;
import com.weave.project.dto.ProjectCreateResponse;
import com.weave.project.entity.Project;
import com.weave.project.entity.enums.ContractType;
import com.weave.project.entity.enums.ProjectStatus;
import com.weave.project.repository.BaselineRepository;
import com.weave.project.repository.ProjectRepository;
import com.weave.project.repository.RateCardVersionRepository;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ProjectServiceFacadeIntegrationTest {

    @Test
    void createsTheRequestedProjectManagerThroughCommonFacadeInTheSameTransaction() {
        ProjectRepository projects = mock(ProjectRepository.class);
        CommonFacade commonFacade = mock(CommonFacade.class);
        ProjectService service = new ProjectService(projects, mock(BaselineRepository.class),
                mock(RateCardVersionRepository.class), mock(ProjectAccessChecker.class), commonFacade,
                mock(ChangeRequestFacade.class));
        UUID companyId = UUID.randomUUID();
        UUID creatorId = UUID.randomUUID();
        UUID requestedPmId = UUID.randomUUID();
        CurrentMember creator = new CurrentMember(companyId, creatorId, CompanyRole.PM);
        ProjectCreateRequest request = new ProjectCreateRequest("고객사", "신규 프로젝트", ContractType.FIXED_PRICE,
                null, null, "KRW", requestedPmId);
        UUID projectId = UUID.randomUUID();
        Project saved = mock(Project.class);
        when(saved.getProjectId()).thenReturn(projectId);
        when(saved.getProjectStatus()).thenReturn(ProjectStatus.PREPARING);
        when(saved.getCustomerName()).thenReturn("고객사");
        when(saved.getProjectName()).thenReturn("신규 프로젝트");
        when(saved.getContractType()).thenReturn(ContractType.FIXED_PRICE);
        when(saved.getProjectCurrency()).thenReturn("KRW");
        when(projects.save(any(Project.class))).thenReturn(saved);

        ProjectCreateResponse response = service.create(creator, request);

        assertEquals("PREPARING", response.projectStatus().name());
        verify(commonFacade).addProjectMember(eq(companyId), eq(response.projectId()), eq(requestedPmId),
                eq(ProjectRole.PM), eq(creatorId));
        verify(commonFacade).recordAudit(any());
    }
}
