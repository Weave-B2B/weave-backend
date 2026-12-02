package com.weave.project.service;

import com.weave.project.dto.*;
import com.weave.project.entity.Project;
import com.weave.project.repository.*;
import com.weave.common.facade.CommonFacade;
import com.weave.changerequest.facade.ChangeRequestFacade;
import com.weave.global.auth.*;
import jakarta.validation.Validation;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProjectCreationDescriptionTest {
    @Test void creationPersistsDescriptionAndDetailReturnsIt() {
        ProjectRepository projects=mock(ProjectRepository.class);
        var access=mock(ProjectAccessChecker.class);
        var common=mock(CommonFacade.class);
        var service=new ProjectService(projects,mock(BaselineRepository.class),mock(RateCardVersionRepository.class),access,common,mock(ChangeRequestFacade.class));
        when(projects.save(any())).thenAnswer(call -> { Project project=call.getArgument(0); ReflectionTestUtils.setField(project,"projectId",UUID.randomUUID()); return project; });
        var actor=new CurrentMember(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),CompanyRole.ADMIN);
        var request=new ProjectCreateRequest("새 프로젝트","고객사",null,null,null,null,null,null,null,"  목적과 범위\n두 번째 줄  ");
        var response=service.create(actor,request);
        var saved=org.mockito.ArgumentCaptor.forClass(Project.class); verify(projects).save(saved.capture());
        assertEquals("목적과 범위\n두 번째 줄",saved.getValue().getProjectDescription());
        var detail=ProjectDetailResponse.of(saved.getValue(),List.of(),null,null,null,null,ProjectDetailResponse.Summary.empty());
        assertEquals(saved.getValue().getProjectDescription(),detail.projectDescription());
        assertEquals(response.projectId(),detail.projectId());
    }
    @Test void descriptionIsOptionalButCannotExceed5000Characters() {
        try(var factory=Validation.buildDefaultValidatorFactory()) {
            var validator=factory.getValidator();
            assertTrue(validator.validate(new ProjectCreateRequest("새 프로젝트","고객사",null,null,null,null,null,null,null,null)).isEmpty());
            assertTrue(validator.validate(new ProjectCreateRequest("새 프로젝트","고객사",null,null,null,null,null,null,null,"a".repeat(5000))).isEmpty());
            assertFalse(validator.validate(new ProjectCreateRequest("새 프로젝트","고객사",null,null,null,null,null,null,null,"a".repeat(5001))).isEmpty());
        }
    }
}
