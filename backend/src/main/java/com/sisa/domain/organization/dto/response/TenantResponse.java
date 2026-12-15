package com.sisa.domain.organization.dto.response;

import com.sisa.domain.organization.entity.OrganizationStatus;

public record TenantResponse(String id, String name, OrganizationStatus status) {}
