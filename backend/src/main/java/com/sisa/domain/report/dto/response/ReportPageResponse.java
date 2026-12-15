package com.sisa.domain.report.dto.response;

import java.util.List;
import org.springframework.data.domain.Page;

/** 업무 보고서 목록 조회에 사용되는 페이지 응답 DTO (RPT-API-05, 07). */
public record ReportPageResponse<T>(

    // 현재 페이지에 포함된 데이터 목록
    List<T> items,

    // 현재 페이지 번호 (0부터 시작)
    int page,

    // 한 페이지에 표시할 최대 데이터 개수
    int size,

    // 전체 데이터 개수
    long totalElements,

    // 전체 페이지 개수
    int totalPages) {

  /** Spring Data JPA의 Page 객체를 API 응답 DTO로 변환한다. */
  public static <T> ReportPageResponse<T> from(Page<T> result) {

    return new ReportPageResponse<>(

        // 현재 페이지에 포함된 데이터
        result.getContent(),

        // 현재 페이지 번호
        result.getNumber(),

        // 페이지 크기
        result.getSize(),

        // 전체 데이터 개수
        result.getTotalElements(),

        // 전체 페이지 개수
        result.getTotalPages());
  }
}
