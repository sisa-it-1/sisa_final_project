package com.sisa.domain.organization.dto.response;

import java.util.List;
import org.springframework.data.domain.Page;

public record OrganizationPageResponse<T>(
    List<T> items, int page, int size, long totalElements, int totalPages) {
  public static <T> OrganizationPageResponse<T> from(Page<T> result) {
    return new OrganizationPageResponse<>(
        result.getContent(),
        result.getNumber(),
        result.getSize(),
        result.getTotalElements(),
        result.getTotalPages());
  }
}
