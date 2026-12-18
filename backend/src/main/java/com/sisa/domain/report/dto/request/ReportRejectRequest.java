package com.sisa.domain.report.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/** 업무 보고서 반려 요청 DTO (RPT-API-09). */
public record ReportRejectRequest(

    // 보고서를 반려하는 사유
    // 공백만 입력하거나 최대 허용 길이를 초과할 수 없다.
    @NotBlank @Size(max = 1000) String reason,

    // 사용자가 조회한 보고서의 버전
    @NotNull @PositiveOrZero Long version) {}
