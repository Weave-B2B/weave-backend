package com.weave.scope.controller;

import com.weave.global.auth.CurrentMember;
import com.weave.scope.dto.ScopeSummaryResponse;
import com.weave.scope.service.ScopeSummaryService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

/**
 * CR 범위 요약 — C-11
 *
 * G의 프로젝트 접근 권한과 B의 변경 요청 소속을 서비스에서 검증한다.
 */
@RestController
@RequestMapping("/api/v1/projects/{projectId}/change-requests/{changeRequestId}/scope-summary")
@RequiredArgsConstructor
public class ScopeSummaryController {

    private final ScopeSummaryService scopeSummaryService;

    // C-11 CR 범위 요약 조회
    @GetMapping
    public ResponseEntity<ScopeSummaryResponse> summarize(
            @PathVariable("projectId") UUID projectId,

            @PathVariable("changeRequestId") UUID changeRequestId,
            CurrentMember member
    ) {
        return ResponseEntity.ok(scopeSummaryService.summarize(projectId, changeRequestId, member.companyMemberId()));
    }
}
