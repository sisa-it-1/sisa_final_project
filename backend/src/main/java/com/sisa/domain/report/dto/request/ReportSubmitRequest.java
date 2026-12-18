package com.sisa.domain.report.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.util.List;

/** 업무 보고서 제출 및 재제출 요청 DTO (RPT-API-04). */
public record ReportSubmitRequest(

    // 업무 수행 내용 (최소 1자, 최대 10000자)
    @NotBlank @Size(max = 10000) String memo,

    // 보고서에 첨부할 사진 ID 목록 (최소 1개, 최대 3개)
    // API 설계에 따라 ID는 문자열로 전달받는다.
    @NotNull @Size(min = 1, max = 3) List<@NotBlank @Pattern(regexp = "[1-9][0-9]{0,18}") String> attachmentIds,

    // 업무 배정의 동시 수정 충돌을 방지하기 위한 버전
    @NotNull @PositiveOrZero Long assignmentVersion) {}
