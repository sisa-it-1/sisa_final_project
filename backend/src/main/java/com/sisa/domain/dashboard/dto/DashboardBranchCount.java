package com.sisa.domain.dashboard.dto;

public record DashboardBranchCount(
    Long branchId,
    String branchName,
    Long totalCount,
    Long assignedCount,
    Long inReviewCount,
    Long approvedCount,
    Long rejectedCount,
    Long cancelledCount) {}
