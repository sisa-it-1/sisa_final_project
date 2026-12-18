package com.sisa.domain.organization.dto.request;

import jakarta.validation.constraints.NotBlank;
import org.hibernate.validator.constraints.CodePointLength;

public record BranchCreateRequest(
    @NotBlank @CodePointLength(max = 100) String name, @CodePointLength(max = 255) String address) {
  public BranchCreateRequest {
    if (name != null) {
      name = name.strip();
    }
  }
}
