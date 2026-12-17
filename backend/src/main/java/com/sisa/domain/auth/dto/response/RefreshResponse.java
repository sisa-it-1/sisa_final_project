package com.sisa.domain.auth.dto.response;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.sisa.global.security.AuthScope;
import com.sisa.global.security.TenantContext;
import java.util.Objects;

public record RefreshResponse(
    String accessToken,
    String tokenType,
    long expiresIn,
    LoginUserResponse user,
    @JsonIgnore TenantContext tenantContext) {

  public RefreshResponse {

    Objects.requireNonNull(tenantContext, "Tenant context must not be null.");
  }

  @JsonProperty("scope")
  public AuthScope scope() {

    return tenantContext.scope();
  }

  @JsonProperty("tenantId")
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public String tenantId() {

    Long tenantId = tenantContext.tenantId();

    return tenantId == null ? null : tenantId.toString();
  }

  @Override
  public String toString() {

    return "RefreshResponse[REDACTED]";
  }
}
