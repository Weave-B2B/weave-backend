package com.weave.project.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** A-18 기준선 변경 — documentVersionIds는 새 기준선에 넣을 버전 "전체" */
public record BaselineCreateRequest(
        @NotEmpty List<@NotNull UUID> documentVersionIds,
        @NotNull LocalDate baselineEffectiveDate,
        @NotBlank String changeReason,
        /** E-10 최종 합의 기준선은 ProjectFacade.createBaselineFromAgreement로 생성·연결한다. */
        UUID changeAgreementId
) {
}
