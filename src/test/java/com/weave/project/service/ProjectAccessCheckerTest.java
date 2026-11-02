package com.weave.project.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.weave.common.dto.ProjectRole;
import com.weave.common.facade.CommonFacade;
import com.weave.global.auth.CompanyRole;
import com.weave.global.auth.CurrentMember;
import com.weave.global.exception.BusinessException;
import com.weave.global.exception.GlobalErrorCode;
import com.weave.project.entity.Project;
import com.weave.project.repository.ProjectRepository;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

class ProjectAccessCheckerTest {

    @Test
    void memberAccessDelegatesToCommonFacadeAfterProjectCompanyCheck() {
        UUID projectId = UUID.randomUUID();
        CurrentMember member = new CurrentMember(UUID.randomUUID(), UUID.randomUUID(), CompanyRole.MEMBER);
        Project project = mock(Project.class);
        ProjectRepository projects = mock(ProjectRepository.class);
        CommonFacade commonFacade = mock(CommonFacade.class);
        ObjectProvider<CommonFacade> provider = provider(commonFacade);
        when(projects.findByProjectIdAndCompanyId(projectId, member.companyId())).thenReturn(Optional.of(project));
        when(project.getProjectId()).thenReturn(projectId);

        Project actual = new ProjectAccessChecker(projects, provider).getProjectAsMember(projectId, member);

        assertEquals(project, actual);
        verify(commonFacade).assertProjectAccess(member.companyMemberId(), projectId);
    }

    @Test
    void pmAccessRequiresPmProjectRole() {
        UUID projectId = UUID.randomUUID();
        CurrentMember member = new CurrentMember(UUID.randomUUID(), UUID.randomUUID(), CompanyRole.PM);
        Project project = mock(Project.class);
        ProjectRepository projects = mock(ProjectRepository.class);
        CommonFacade commonFacade = mock(CommonFacade.class);
        when(projects.findByProjectIdAndCompanyId(projectId, member.companyId())).thenReturn(Optional.of(project));
        when(project.getProjectId()).thenReturn(projectId);
        when(commonFacade.getProjectRole(projectId, member.companyMemberId())).thenReturn(Optional.of(ProjectRole.MEMBER));

        BusinessException exception = assertThrows(BusinessException.class,
                () -> new ProjectAccessChecker(projects, provider(commonFacade)).getProjectAsPm(projectId, member));

        assertEquals(GlobalErrorCode.FORBIDDEN, exception.getErrorCode());
    }

    @SuppressWarnings("unchecked")
    private ObjectProvider<CommonFacade> provider(CommonFacade facade) {
        ObjectProvider<CommonFacade> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(facade);
        return provider;
    }
}
