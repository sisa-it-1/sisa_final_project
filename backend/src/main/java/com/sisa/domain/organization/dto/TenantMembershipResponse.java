package com.sisa.domain.organization.dto;

import com.sisa.domain.organization.entity.TenantRole;

public record TenantMembershipResponse(Long tenantId, String tenantName, TenantRole role) {}
