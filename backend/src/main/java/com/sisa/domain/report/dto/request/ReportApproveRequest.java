package com.sisa.domain.report.dto.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

/** 업무 보고서 승인 요청 DTO (RPT-API-08). */
public record ReportApproveRequest(

    // 사용자가 조회한 보고서의 버전
    // 다른 검토자가 먼저 처리한 경우 중복 승인을 방지한다.
    @NotNull @PositiveOrZero Long version) {}
