package com.weave.common.facade;
import com.weave.common.dto.*;
import com.weave.common.entity.*;
import com.weave.common.exception.ProjectPermissionErrorCode;
import com.weave.common.repository.*;
import com.weave.common.service.AuditEventService;
import com.weave.global.exception.BusinessException;
import com.weave.project.dto.ProjectMembershipContext;
import com.weave.project.facade.ProjectFacade;
import java.util.*;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class ProjectReadOnlyPermissionTest {
    UUID memberId=UUID.randomUUID(),projectId=UUID.randomUUID(),companyId=UUID.randomUUID();
    CompanyMemberRepository members=mock(CompanyMemberRepository.class);
    ProjectMemberRepository assignments=mock(ProjectMemberRepository.class);
    ProjectFacade projects=mock(ProjectFacade.class);
    CommonFacade common=new CommonFacade(members,assignments,mock(AuditEventService.class),projects);
    CompanyMember member=mock(CompanyMember.class);
    ProjectMember assignment=mock(ProjectMember.class);
    @BeforeEach void setup() {
        Company company=mock(Company.class);when(company.getCompanyId()).thenReturn(companyId);
        when(member.getCompany()).thenReturn(company);when(member.getMemberStatus()).thenReturn("ACTIVE");when(member.getMemberRole()).thenReturn("MEMBER");
        when(members.findById(memberId)).thenReturn(Optional.of(member));
        when(projects.findMembershipContext(projectId)).thenReturn(Optional.of(new ProjectMembershipContext(projectId,companyId)));
        when(assignments.existsByProjectIdAndCompanyMember_CompanyMemberIdAndRemovedAtIsNull(projectId,memberId)).thenReturn(true);
        when(assignments.findByProjectIdAndCompanyMember_CompanyMemberIdAndRemovedAtIsNull(projectId,memberId)).thenReturn(Optional.of(assignment));
    }
    @Test void viewerCanReadButCannotWriteOrCreateChangeRequest() {
        when(assignment.getProjectRole()).thenReturn("VIEWER");
        assertTrue(common.getProjectAccess(memberId,projectId).readOnly());
        assertDoesNotThrow(()->common.assertProjectAccess(memberId,projectId));
        var error=assertThrows(BusinessException.class,()->common.assertProjectWriteAccess(memberId,projectId));
        assertEquals(ProjectPermissionErrorCode.PROJECT_READ_ONLY,error.getErrorCode());
        assertThrows(BusinessException.class,()->common.assertChangeRequestPermission(memberId,projectId,ChangeRequestAction.CREATE));
    }
    @Test void memberIsNotBlanketReadOnlyButStillCannotActAsPm() {
        when(assignment.getProjectRole()).thenReturn("MEMBER");
        assertFalse(common.getProjectAccess(memberId,projectId).readOnly());
        assertDoesNotThrow(()->common.assertChangeRequestPermission(memberId,projectId,ChangeRequestAction.CREATE));
        assertThrows(BusinessException.class,()->common.assertChangeRequestPermission(memberId,projectId,ChangeRequestAction.UPDATE));
    }
    @Test void pmDoesNotNeedCompanyEmailVerificationToWrite() {
        when(assignment.getProjectRole()).thenReturn("PM");
        assertDoesNotThrow(()->common.assertChangeRequestPermission(memberId,projectId,ChangeRequestAction.UPDATE));
    }
    @Test void explicitViewerAssignmentAlsoRestrictsApprovalFlag() {
        when(assignment.getProjectRole()).thenReturn("VIEWER");when(member.getCanApprove()).thenReturn(true);
        assertThrows(BusinessException.class,()->common.assertCanApprove(memberId,projectId));
    }
    @Test void removedOrMissingMembershipDoesNotGrantWriteAccess() {
        when(assignments.findByProjectIdAndCompanyMember_CompanyMemberIdAndRemovedAtIsNull(projectId,memberId)).thenReturn(Optional.empty());
        when(assignments.existsByProjectIdAndCompanyMember_CompanyMemberIdAndRemovedAtIsNull(projectId,memberId)).thenReturn(false);
        assertThrows(BusinessException.class,()->common.assertProjectWriteAccess(memberId,projectId));
        assertThrows(BusinessException.class,()->common.getProjectAccess(memberId,projectId));
    }
    @Test void accessSummaryNeverLeaksAnotherCompanyProject() {
        when(projects.findMembershipContext(projectId)).thenReturn(Optional.of(new ProjectMembershipContext(projectId,UUID.randomUUID())));
        assertThrows(BusinessException.class,()->common.getProjectAccess(memberId,projectId));
    }
}
