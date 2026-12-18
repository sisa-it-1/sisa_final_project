package com.sisa.domain.organization.dto.response;

import com.sisa.domain.organization.entity.TenantRole;
import java.util.List;

public record MyTenantsResponse(List<Item> items) {
  public record Item(String tenantId, String name, String membershipId, TenantRole role) {
    public Item(Long tenantId, String name, Long membershipId, TenantRole role) {
      this(tenantId.toString(), name, membershipId.toString(), role);
    }
  }
}
