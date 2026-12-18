package com.sisa.domain.report.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 업무 보고서 엔티티의 상태 변경 및 유효성 검사 테스트. */
class ReportTest {

  // 테스트에서 공통으로 사용할 보고서 제출 시간
  private static final LocalDateTime SUBMITTED_AT = LocalDateTime.of(2026, 12, 11, 10, 0);

  // 테스트에서 공통으로 사용할 관리자 검토 시간
  private static final LocalDateTime REVIEWED_AT = LocalDateTime.of(2026, 12, 11, 11, 0);

  /** 각 테스트에서 사용할 기본 보고서를 생성한다. */
  private Report createReport() {
    return Report.create(1L, 10L, 1, 100L, "업무 수행 완료", SUBMITTED_AT);
  }

  @Test
  @DisplayName("보고서를 생성하면 검토 대기 상태가 된다")
  void createReportSuccessfully() {

    // 보고서 생성
    Report report = createReport();

    // 초기 상태 및 저장된 데이터 확인
    assertEquals(ReportStatus.SUBMITTED, report.getStatus());
    assertEquals(1L, report.getTenantId());
    assertEquals(10L, report.getAssignmentId());
    assertEquals(1, report.getRevisionNo());
    assertEquals(100L, report.getSubmittedBy());
    assertEquals("업무 수행 완료", report.getMemo());
    assertEquals(SUBMITTED_AT, report.getSubmittedAt());

    // 최초 제출 시 검토 정보는 존재하지 않는다.
    assertNull(report.getReviewedBy());
    assertNull(report.getReviewedAt());
    assertNull(report.getRejectionReason());

    assertTrue(report.isSubmitted());
  }

  @Test
  @DisplayName("검토 대기 보고서를 승인할 수 있다")
  void approveReportSuccessfully() {

    Report report = createReport();

    // 관리자 ID 200번이 보고서를 승인한다.
    report.approve(200L, REVIEWED_AT);

    // 승인 상태 및 관리자 정보 확인
    assertEquals(ReportStatus.APPROVED, report.getStatus());
    assertEquals(200L, report.getReviewedBy());
    assertEquals(REVIEWED_AT, report.getReviewedAt());
    assertNull(report.getRejectionReason());
  }

  @Test
  @DisplayName("검토 대기 보고서를 반려할 수 있다")
  void rejectReportSuccessfully() {

    Report report = createReport();

    // 반려 사유와 함께 보고서를 반려한다.
    report.reject(200L, REVIEWED_AT, "사진이 부족합니다.");

    // 반려 상태 및 반려 사유 확인
    assertEquals(ReportStatus.REJECTED, report.getStatus());
    assertEquals(200L, report.getReviewedBy());
    assertEquals(REVIEWED_AT, report.getReviewedAt());
    assertEquals("사진이 부족합니다.", report.getRejectionReason());
  }

  @Test
  @DisplayName("이미 승인된 보고서는 다시 승인할 수 없다")
  void cannotApproveAlreadyApprovedReport() {

    Report report = createReport();

    report.approve(200L, REVIEWED_AT);

    // 이미 승인된 보고서를 다시 승인하면 예외가 발생한다.
    assertThrows(IllegalStateException.class, () -> report.approve(201L, REVIEWED_AT));
  }

  @Test
  @DisplayName("이미 반려된 보고서는 승인할 수 없다")
  void cannotApproveRejectedReport() {

    Report report = createReport();

    report.reject(200L, REVIEWED_AT, "내용 수정 필요");

    // 반려된 보고서를 승인하려고 하면 예외가 발생한다.
    assertThrows(IllegalStateException.class, () -> report.approve(200L, REVIEWED_AT));
  }

  @Test
  @DisplayName("반려 사유가 비어 있으면 반려할 수 없다")
  void cannotRejectWithoutReason() {

    Report report = createReport();

    // 공백만 입력한 반려 사유는 허용하지 않는다.
    assertThrows(IllegalArgumentException.class, () -> report.reject(200L, REVIEWED_AT, "   "));

    // 반려 실패 후에도 검토 대기 상태를 유지한다.
    assertEquals(ReportStatus.SUBMITTED, report.getStatus());
  }

  @Test
  @DisplayName("반려 사유는 1000자를 초과할 수 없다")
  void cannotRejectWithTooLongReason() {

    Report report = createReport();

    // 1001자의 반려 사유를 생성한다.
    String reason = "가".repeat(1001);

    assertThrows(IllegalArgumentException.class, () -> report.reject(200L, REVIEWED_AT, reason));

    assertEquals(ReportStatus.SUBMITTED, report.getStatus());
  }

  @Test
  @DisplayName("보고서 제출 회차는 반드시 1 이상이어야 한다")
  void cannotCreateReportWithInvalidRevision() {

    // 제출 회차를 0으로 설정하면 예외가 발생한다.
    assertThrows(
        IllegalArgumentException.class,
        () -> Report.create(1L, 10L, 0, 100L, "업무 수행 완료", SUBMITTED_AT));
  }
}
