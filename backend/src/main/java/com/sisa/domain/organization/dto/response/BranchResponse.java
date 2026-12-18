package com.sisa.domain.organization.dto.response;

import com.sisa.domain.organization.entity.OrganizationStatus;

public record BranchResponse(String id, String name, String address, OrganizationStatus status) {}
