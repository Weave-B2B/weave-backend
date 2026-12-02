package com.weave.common.config;
import com.weave.common.facade.CommonFacade;
import com.weave.common.exception.ProjectPermissionErrorCode;
import com.weave.global.auth.*;
import com.weave.global.exception.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.*;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
@SpringJUnitWebConfig(ProjectReadOnlyWebConfigTest.Config.class)
class ProjectReadOnlyWebConfigTest {
    @Configuration @EnableWebMvc @Import({ProjectReadOnlyWebConfig.class,GlobalExceptionHandler.class})
    static class Config {
        @Bean CurrentMemberProvider members(){return mock(CurrentMemberProvider.class);}
        @Bean CommonFacade common(){return mock(CommonFacade.class);}
        @Bean Probe probe(){return new Probe();}
    }
    @RestController static class Probe {
        AtomicInteger writes=new AtomicInteger();
        @PostMapping({"/api/v1/projects", "/api/v1/companies", "/api/v1/auth/logout"}) String create(){writes.incrementAndGet();return "ok";}
        @RequestMapping("/api/v1/projects/{projectId}/change-requests") String work(@PathVariable String projectId){writes.incrementAndGet();return "ok";}
    }
    @Autowired WebApplicationContext context;
    @Autowired CommonFacade common;
    @Autowired CurrentMemberProvider members;
    @Autowired Probe probe;
    MockMvc mvc;
    UUID memberId=UUID.randomUUID(),projectId=UUID.randomUUID();
    @BeforeEach void setup(){reset(common,members);probe.writes.set(0);when(members.resolve(any())).thenReturn(Optional.of(new CurrentMember(UUID.randomUUID(),UUID.randomUUID(),memberId,CompanyRole.PM)));mvc=MockMvcBuilders.webAppContextSetup(context).build();}
    @ParameterizedTest @ValueSource(strings={"/api/v1/projects","/api/v1/companies","/api/v1/auth/logout"})
    void onboardingAndCreationAreNeverGatedByCompanyEmail(String path) throws Exception {
        mvc.perform(post(path)).andExpect(status().isOk());verifyNoInteractions(common);
    }
    @Test void viewerWriteIsRejectedBeforeBusinessCode() throws Exception {
        doThrow(new BusinessException(ProjectPermissionErrorCode.PROJECT_READ_ONLY)).when(common).assertProjectNotReadOnly(memberId,projectId);
        mvc.perform(post("/api/v1/projects/{projectId}/change-requests",projectId)).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("COMMON_PROJECT_READ_ONLY"));
        assertEquals(0,probe.writes.get());
    }
    @Test void permittedMemberCanProceedToExistingBusinessPermissionChecks() throws Exception {
        mvc.perform(post("/api/v1/projects/{projectId}/change-requests",projectId)).andExpect(status().isOk());verify(common).assertProjectNotReadOnly(memberId,projectId);
    }
    @Test void readsDoNotRequireWritePermission() throws Exception {
        mvc.perform(get("/api/v1/projects/{projectId}/change-requests",projectId)).andExpect(status().isOk());verifyNoInteractions(common);
    }
}
