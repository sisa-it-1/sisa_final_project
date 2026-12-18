package com.sisa.domain.organization.dto.request;

import jakarta.validation.constraints.NotBlank;
import org.hibernate.validator.constraints.CodePointLength;

public record TenantUpdateRequest(@NotBlank @CodePointLength(max = 100) String name) {

  public TenantUpdateRequest {
    if (name != null) {
      name = name.strip();
    }
  }
}
