package com.weave.project.service;

import com.weave.billing.dto.ProjectUnbilledSummary;
import com.weave.billing.facade.BillingFacade;
import com.weave.changerequest.dto.ChangeRequestCount;
import com.weave.changerequest.facade.ChangeRequestFacade;
import com.weave.common.dto.MemberSummary;
import com.weave.common.dto.ProjectRole;
import com.weave.common.facade.CommonFacade;
import com.weave.global.auth.CompanyRole;
import com.weave.global.auth.CurrentMember;
import com.weave.project.dto.ProjectListQuery;
import com.weave.project.dto.ProjectListResponse;
import com.weave.project.dto.ProjectListSummaryResponse;
import com.weave.project.dto.ProjectListTab;
import com.weave.project.dto.ProjectScope;
import com.weave.project.entity.Project;
import com.weave.project.entity.enums.ContractType;
import com.weave.project.entity.enums.ProjectStatus;
import com.weave.project.repository.ProjectRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProjectListServiceTest {

    private final com.weave.project.repository.BaselineRepository baselines = mock(com.weave.project.repository.BaselineRepository.class);
    private final ProjectRepository projectRepository = mock(ProjectRepository.class);
    private final CommonFacade commonFacade = mock(CommonFacade.class);
    private final ChangeRequestFacade changeRequestFacade = mock(ChangeRequestFacade.class);
    private final BillingFacade billingFacade = mock(BillingFacade.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<CommonFacade> provider = mock(ObjectProvider.class);
    private final UUID companyId = UUID.randomUUID();
    private final CurrentMember me = new CurrentMember(UUID.randomUUID(), companyId, UUID.randomUUID(), CompanyRole.PM);
    private ProjectListService service;
    private Project mono;
    private Project route;
    private Project done;

    @BeforeEach
    void setUp() {
        when(provider.getObject()).thenReturn(commonFacade);
        service = new ProjectListService(projectRepository, provider, changeRequestFacade, billingFacade, baselines);
        mono = project("모노마켓 커머스 구축", "모노마켓", LocalDate.of(2026, 9, 1), LocalDate.of(2026, 11, 27),
                ProjectStatus.IN_PROGRESS);
        mono.changeDisplayInfo(new BigDecimal("120000000"), "SI 업체");
        route = project("루트픽 구축", "루비콘", LocalDate.of(2026, 12, 1), LocalDate.of(2027, 2, 1),
                ProjectStatus.PREPARING);
        done = project("오브리빙, \"리뉴얼\"", "오브젝트", LocalDate.of(2026, 1, 1), LocalDate.of(2026, 3, 1),
                ProjectStatus.COMPLETED);
        when(projectRepository.findByCompanyIdOrderByCreatedAtDesc(companyId)).thenReturn(List.of(mono, route, done));
        when(commonFacade.getProjectIdsOf(me.companyMemberId())).thenReturn(Set.of(mono.getProjectId(), done.getProjectId()));
        when(commonFacade.getProjectManagers(anyCollection())).thenReturn(Map.of(
                mono.getProjectId(), List.of(new MemberSummary(me.companyMemberId(), "이석현", "me@weave.dev")),
                route.getProjectId(), List.of(new MemberSummary(UUID.randomUUID(), "박PM", "pm@weave.dev"))));
        when(changeRequestFacade.countChangeRequests(any())).thenReturn(Map.of(
                mono.getProjectId(), new ChangeRequestCount(2, 5),
                route.getProjectId(), new ChangeRequestCount(1, 1)));
    }

    @Test
    void 탭_건수는_탭과_상관없이_세고_목록은_탭으로_거른다() {
        ProjectListResponse response = service.list(me,
                new ProjectListQuery(ProjectScope.ALL, ProjectListTab.IN_PROGRESS, null, null, null), 0, 20);

        assertEquals(new ProjectListResponse.TabCounts(2, 1, 3), response.tabCounts());
        assertEquals(2, response.totalElements());
        ProjectListResponse.Item first = response.content().get(0);
        assertEquals("이석현", first.pmName());
        assertEquals(5, first.changeRequestCount());
        assertEquals(2, first.openChangeRequestCount());
        assertEquals(ContractType.FIXED_PRICE, first.contractType());
        assertEquals(ProjectRole.PM, first.myProjectRole());
        ProjectListResponse.Item second = response.content().get(1);
        assertEquals("박PM", second.pmName());
        assertNull(second.myProjectRole());
        assertNull(second.needsReviewCount());
    }

    @Test
    void 내_프로젝트_고객사_기간_검색으로_거른다() {
        assertEquals(2, service.list(me, new ProjectListQuery(ProjectScope.MINE, null, null, null, null), 0, 20)
                .totalElements());
        assertEquals(1, service.list(me, new ProjectListQuery(null, null, "루비콘", null, null), 0, 20)
                .totalElements());
        assertEquals(List.of(mono.getProjectId()), service.list(me,
                new ProjectListQuery(null, null, null, YearMonth.of(2026, 11), null), 0, 20)
                .content().stream().map(ProjectListResponse.Item::projectId).toList());
        assertEquals(1, service.list(me, new ProjectListQuery(null, null, null, null, "모노"), 0, 20)
                .totalElements());
    }

    @Test
    void 요약_카드의_처리_중은_B의_진행_중_변경요청으로_세고_나머지는_연결_전이라_null() {
        ProjectListSummaryResponse summary = service.summary(me, ProjectScope.ALL);

        assertEquals(new ProjectListSummaryResponse.InProgress(3L, 2L), summary.inProgress());
        assertNull(summary.needsReview().count());
        assertNull(summary.negotiating().count());
        assertTrue(summary.unbilled().isEmpty());
    }

    @Test
    void 요약_카드의_미청구는_F의_프로젝트_미청구를_통화별로_합산한다() {
        // mono: KRW 1,000,000 · 2건, route: KRW 500,000 · 1건 → 통화별로 한 줄로 합산된다
        when(billingFacade.getProjectUnbilledSummaries(any())).thenReturn(Map.of(
                mono.getProjectId(), List.of(new ProjectUnbilledSummary("KRW", new BigDecimal("1000000.00"), 2L)),
                route.getProjectId(), List.of(new ProjectUnbilledSummary("KRW", new BigDecimal("500000.00"), 1L))));

        ProjectListSummaryResponse summary = service.summary(me, ProjectScope.ALL);

        assertEquals(List.of(new ProjectListSummaryResponse.Unbilled("KRW", new BigDecimal("1500000.00"), 3L)),
                summary.unbilled());
    }

    @Test
    void 미청구는_통화가_다르면_나눠서_통화_이름순으로_준다() {
        when(billingFacade.getProjectUnbilledSummaries(any())).thenReturn(Map.of(
                mono.getProjectId(), List.of(
                        new ProjectUnbilledSummary("USD", new BigDecimal("100.00"), 1L),
                        new ProjectUnbilledSummary("KRW", new BigDecimal("2000000.00"), 1L))));

        ProjectListSummaryResponse summary = service.summary(me, ProjectScope.ALL);

        assertEquals(List.of(
                        new ProjectListSummaryResponse.Unbilled("KRW", new BigDecimal("2000000.00"), 1L),
                        new ProjectListSummaryResponse.Unbilled("USD", new BigDecimal("100.00"), 1L)),
                summary.unbilled());
    }

    @Test
    void 요약_카드_미청구는_프로젝트마다_파사드를_부르지_않고_한번에_조회한다() {
        when(billingFacade.getProjectUnbilledSummaries(any())).thenReturn(Map.of());

        assertEquals(List.of(), service.summary(me, ProjectScope.ALL).unbilled());
        verify(billingFacade, times(1)).getProjectUnbilledSummaries(any());
        verify(billingFacade, never()).getProjectUnbilledSummary(any());
    }

    @Test
    void 내보내기는_BOM_CSV이고_쉼표와_따옴표를_감싼다() {
        String csv = new String(service.export(me, new ProjectListQuery(null, ProjectListTab.COMPLETED, null, null, null)),
                StandardCharsets.UTF_8);

        assertTrue(csv.startsWith("프로젝트명,"));
        assertTrue(csv.contains("\"오브리빙, \"\"리뉴얼\"\"\",오브젝트"));
        assertEquals(2, csv.split("\r\n").length);
    }

    private Project project(String name, String customer, LocalDate start, LocalDate end, ProjectStatus status) {
        Project project = Project.create(companyId, customer, name, ContractType.FIXED_PRICE, start, end, "KRW",
                me.companyMemberId());
        ReflectionTestUtils.setField(project, "projectId", UUID.randomUUID());
        project.changeStatus(status);
        return project;
    }
    @Test
    void 현재_기준선은_목록_전체에_한번만_조회한다() {
        var baseline=mock(com.weave.project.entity.Baseline.class);
        when(baseline.getProject()).thenReturn(mono);when(baseline.getBaselineVersionNo()).thenReturn(2);
        when(baseline.getBaselineId()).thenReturn(UUID.randomUUID());
        when(baselines.findActiveForProjects(anyCollection(),any())).thenReturn(List.of(baseline));
        var response=service.list(me,new ProjectListQuery(null,null,null,null,null),0,20);
        assertEquals(2,response.content().get(0).currentBaseline().baselineVersionNo());
        assertNull(response.content().get(1).currentBaseline());
        verify(baselines,times(1)).findActiveForProjects(anyCollection(),any());
    }
}
