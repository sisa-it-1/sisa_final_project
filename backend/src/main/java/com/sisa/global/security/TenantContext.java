package com.sisa.global.security;

public record TenantContext(AuthScope scope, Long tenantId) {

  public TenantContext {

    if (scope == null) {

      throw new IllegalArgumentException("Auth scope must not be null.");
    }

    switch (scope) {
      case ACCOUNT -> {
        if (tenantId != null) {

          throw new IllegalArgumentException("ACCOUNT scope must not contain a tenant ID.");
        }
      }

      case TENANT -> {
        if (tenantId == null || tenantId <= 0) {

          throw new IllegalArgumentException("TENANT scope requires a positive tenant ID.");
        }
      }
    }
  }

  public static TenantContext account() {

    return new TenantContext(AuthScope.ACCOUNT, null);
  }

  public static TenantContext tenant(Long tenantId) {

    return new TenantContext(AuthScope.TENANT, tenantId);
  }
}
