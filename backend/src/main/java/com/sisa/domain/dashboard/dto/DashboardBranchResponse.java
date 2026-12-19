package com.sisa.domain.dashboard.dto;

import java.math.BigDecimal;
import java.math.RoundingMode;

public record DashboardBranchResponse(
    Long branchId,
    String branchName,
    Long totalCount,
    Long assignedCount,
    Long inReviewCount,
    Long approvedCount,
    Long rejectedCount,
    Long cancelledCount,
    BigDecimal completionRate) {

  public static DashboardBranchResponse from(DashboardBranchCount count) {
    long denominator = count.totalCount() - count.cancelledCount();

    BigDecimal rate =
        denominator == 0
            ? BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)
            : BigDecimal.valueOf(count.approvedCount())
                .multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(denominator), 2, RoundingMode.HALF_UP);

    return new DashboardBranchResponse(
        count.branchId(),
        count.branchName(),
        count.totalCount(),
        count.assignedCount(),
        count.inReviewCount(),
        count.approvedCount(),
        count.rejectedCount(),
        count.cancelledCount(),
        rate);
  }
}
