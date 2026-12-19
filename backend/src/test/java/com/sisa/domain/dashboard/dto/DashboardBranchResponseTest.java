package com.sisa.domain.dashboard.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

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

  @Test
  @DisplayName("분모가 0이면 0.00을 반환한다")
  void completionRateIsZeroWhenNoAssignments() {
    DashboardBranchCount count = new DashboardBranchCount(1L, "서울점", 0L, 0L, 0L, 0L, 0L, 0L);

    assertThat(DashboardBranchResponse.from(count).completionRate()).isEqualTo("0.00");
  }

  @Test
  @DisplayName("승인 건이 없으면 0.00, 모두 승인이면 100.00이다")
  void completionRateBoundaries() {
    DashboardBranchCount none = new DashboardBranchCount(1L, "서울점", 3L, 1L, 1L, 0L, 1L, 0L);
    DashboardBranchCount all = new DashboardBranchCount(1L, "서울점", 4L, 0L, 0L, 3L, 0L, 1L);

    assertThat(DashboardBranchResponse.from(none).completionRate()).isEqualTo("0.00");
    assertThat(DashboardBranchResponse.from(all).completionRate()).isEqualTo("100.00");
  }

  @ParameterizedTest
  @CsvSource({"1, 3, 33.33", "2, 3, 66.67", "1, 8, 12.50"})
  @DisplayName("완료율은 소수 둘째 자리에서 HALF_UP으로 반올림한다")
  void completionRateRoundsHalfUp(long approved, long total, String expected) {
    DashboardBranchCount count =
        new DashboardBranchCount(1L, "서울점", total, total - approved, 0L, approved, 0L, 0L);

    assertThat(DashboardBranchResponse.from(count).completionRate()).isEqualTo(expected);
  }

  @Test
  @DisplayName("취소 건은 전체 건수에는 포함되고 분모에서만 제외된다")
  void cancelledIsCountedButExcludedFromDenominator() {
    DashboardBranchCount count = new DashboardBranchCount(1L, "서울점", 4L, 0L, 0L, 1L, 0L, 3L);

    DashboardBranchResponse response = DashboardBranchResponse.from(count);

    assertThat(response.totalCount()).isEqualTo(4L);
    assertThat(response.cancelledCount()).isEqualTo(3L);
    assertThat(response.completionRate()).isEqualTo("100.00");
  }

  @Test
  @DisplayName("지점 정보와 다섯 상태 건수를 그대로 옮긴다")
  void mapsAllFieldsWithoutChange() {
    DashboardBranchCount count = new DashboardBranchCount(101L, "東京支店", 15L, 1L, 2L, 3L, 4L, 5L);

    DashboardBranchResponse response = DashboardBranchResponse.from(count);

    assertThat(response)
        .extracting(
            DashboardBranchResponse::branchId,
            DashboardBranchResponse::branchName,
            DashboardBranchResponse::totalCount,
            DashboardBranchResponse::assignedCount,
            DashboardBranchResponse::inReviewCount,
            DashboardBranchResponse::approvedCount,
            DashboardBranchResponse::rejectedCount,
            DashboardBranchResponse::cancelledCount)
        .containsExactly(101L, "東京支店", 15L, 1L, 2L, 3L, 4L, 5L);
    assertThat(response.completionRate()).isEqualTo("30.00");
    assertThat(count.totalCount()).isEqualTo(15L);
  }

  @Test
  @DisplayName("응답 목록은 복사된 불변 목록이다")
  void responseListIsImmutableCopy() {
    DashboardBranchResponse branch =
        DashboardBranchResponse.from(new DashboardBranchCount(1L, "서울점", 1L, 1L, 0L, 0L, 0L, 0L));
    List<DashboardBranchResponse> source = new ArrayList<>(List.of(branch));

    DashboardResponse response = new DashboardResponse(source);
    source.clear();

    assertThat(response.branches()).containsExactly(branch);
    assertThatThrownBy(() -> response.branches().add(branch))
        .isInstanceOf(UnsupportedOperationException.class);
  }
}
