package com.weave.common.controller;
import com.weave.common.dto.ProjectAccessView;
import com.weave.common.facade.CommonFacade;
import com.weave.global.auth.CurrentMember;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
@RestController @RequiredArgsConstructor
@RequestMapping("/api/v1/projects/{projectId}/access")
public class ProjectAccessController {
    private final CommonFacade common;
    @GetMapping public ProjectAccessView access(CurrentMember member, @PathVariable UUID projectId) {
        return common.getProjectAccess(member.companyMemberId(), projectId);
    }
}
