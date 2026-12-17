package com.sisa.domain.task.dto;

import java.util.List;
import org.springframework.data.domain.Page;

public record AssignmentListResponse(
    List<AssignmentSummaryResponse> items, int page, int size, long totalElements, int totalPages) {

  public static AssignmentListResponse from(Page<AssignmentSummaryResponse> result) {
    return new AssignmentListResponse(
        result.getContent(),
        result.getNumber(),
        result.getSize(),
        result.getTotalElements(),
        result.getTotalPages());
  }
}
