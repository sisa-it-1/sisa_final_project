package com.sisa.domain.dashboard.dto;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DashboardBranchResponseTest {

  @Test
  @DisplayName("취소 건을 제외하고 승인 완료율을 계산한다")
  void calculateCompletionRate() {
    DashboardBranchCount count = new DashboardBranchCount(1L, "서울점", 10L, 3L, 1L, 4L, 1L, 1L);

    DashboardBranchResponse response = DashboardBranchResponse.from(count);

    assertThat(response.completionRate()).isEqualByComparingTo("44.44");
  }

  @Test
  @DisplayName("취소되지 않은 배정이 없으면 완료율은 0이다")
  void completionRateIsZeroWhenNoActiveAssignments() {
    DashboardBranchCount count = new DashboardBranchCount(1L, "서울점", 2L, 0L, 0L, 0L, 0L, 2L);

    DashboardBranchResponse response = DashboardBranchResponse.from(count);

    assertThat(response.completionRate()).isEqualByComparingTo("0.00");
  }
}
