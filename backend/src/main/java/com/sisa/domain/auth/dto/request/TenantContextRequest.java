package com.sisa.domain.auth.dto.request;

import com.sisa.global.error.BusinessException;
import com.sisa.global.error.CommonErrorCode;
import tools.jackson.databind.JsonNode;

/** Request boundary: preserve JSON type before converting the selected tenant ID. */
public record TenantContextRequest(JsonNode tenantId) {

  public Long requireTenantId() {

    if (tenantId == null || !tenantId.isString()) {
      throw invalidRequest();
    }

    String value = tenantId.stringValue();
    if (!value.matches("[1-9][0-9]{0,18}")) {
      throw invalidRequest();
    }

    try {
      return Long.valueOf(value);
    } catch (NumberFormatException exception) {
      throw invalidRequest();
    }
  }

  private static BusinessException invalidRequest() {
    return new BusinessException(CommonErrorCode.INVALID_REQUEST);
  }

  @Override
  public String toString() {
    return "TenantContextRequest[REDACTED]";
  }
}
