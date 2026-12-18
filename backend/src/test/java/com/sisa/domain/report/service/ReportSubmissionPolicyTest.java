package com.sisa.domain.report.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.sisa.domain.report.entity.Report;
import com.sisa.domain.report.error.ReportErrorCode;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.CommonErrorCode;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 보고서 제출 및 재제출 검증 로직 테스트 (RPT-API-04). */
class ReportSubmissionPolicyTest {

  private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 14, 1, 0);

  @Test
  @DisplayName("첨부파일 ID를 오름차순으로 정렬한다")
  void sortAttachmentIds() {

    List<Long> result = ReportSubmissionPolicy.validateAttachmentIds(List.of("803", "801", "802"));

    assertEquals(List.of(801L, 802L, 803L), result);
  }

  @Test
  @DisplayName("중복된 첨부파일 ID를 거부한다")
  void duplicateAttachmentIds() {

    BusinessException exception =
        assertThrows(
            BusinessException.class,
            () -> ReportSubmissionPolicy.validateAttachmentIds(List.of("801", "801")));

    assertEquals(CommonErrorCode.VALIDATION_FAILED, exception.getErrorCode());
  }

  @Test
  @DisplayName("Long 범위를 초과하는 첨부파일 ID를 거부한다")
  void overflowAttachmentId() {

    BusinessException exception =
        assertThrows(
            BusinessException.class,
            () -> ReportSubmissionPolicy.validateAttachmentIds(List.of("9223372036854775808")));

    assertEquals(CommonErrorCode.VALIDATION_FAILED, exception.getErrorCode());
  }

  @Test
  @DisplayName("첨부파일 ID가 올바른 숫자 형식이 아니면 거부한다")
  void invalidAttachmentId() {

    BusinessException exception =
        assertThrows(
            BusinessException.class,
            () -> ReportSubmissionPolicy.validateAttachmentIds(List.of("abc")));

    assertEquals(CommonErrorCode.VALIDATION_FAILED, exception.getErrorCode());
  }

  @Test
  @DisplayName("첨부파일이 없으면 제출을 거부한다")
  void emptyAttachmentIds() {

    BusinessException exception =
        assertThrows(
            BusinessException.class, () -> ReportSubmissionPolicy.validateAttachmentIds(List.of()));

    assertEquals(CommonErrorCode.VALIDATION_FAILED, exception.getErrorCode());
  }

  @Test
  @DisplayName("첨부파일이 3개를 초과하면 제출을 거부한다")
  void tooManyAttachmentIds() {

    BusinessException exception =
        assertThrows(
            BusinessException.class,
            () ->
                ReportSubmissionPolicy.validateAttachmentIds(List.of("801", "802", "803", "804")));

    assertEquals(CommonErrorCode.VALIDATION_FAILED, exception.getErrorCode());
  }

  @Test
  @DisplayName("최초 제출 시 보고서 회차는 1이다")
  void firstSubmission() {

    int revision = ReportSubmissionPolicy.calculateRevision(Optional.empty(), false);

    assertEquals(1, revision);
  }

  @Test
  @DisplayName("반려된 보고서를 재제출하면 회차가 증가한다")
  void resubmission() {

    Report report = createReport(1);

    // 기존 보고서를 반려 상태로 변경한다.
    report.reject(20L, NOW, "사진을 다시 첨부해 주세요.");

    int revision = ReportSubmissionPolicy.calculateRevision(Optional.of(report), true);

    assertEquals(2, revision);
  }

  @Test
  @DisplayName("기존 보고서가 존재하면 최초 제출을 거부한다")
  void duplicateFirstSubmission() {

    Report report = createReport(1);

    BusinessException exception =
        assertThrows(
            BusinessException.class,
            () -> ReportSubmissionPolicy.calculateRevision(Optional.of(report), false));

    assertEquals(ReportErrorCode.STATE_CONFLICT, exception.getErrorCode());
  }

  @Test
  @DisplayName("검토 대기 상태의 보고서는 재제출할 수 없다")
  void submittedReportCannotResubmit() {

    Report report = createReport(1);

    BusinessException exception =
        assertThrows(
            BusinessException.class,
            () -> ReportSubmissionPolicy.calculateRevision(Optional.of(report), true));

    assertEquals(ReportErrorCode.STATE_CONFLICT, exception.getErrorCode());
  }

  @Test
  @DisplayName("승인된 보고서는 재제출할 수 없다")
  void approvedReportCannotResubmit() {

    Report report = createReport(1);

    // 기존 보고서를 승인 상태로 변경한다.
    report.approve(20L, NOW);

    BusinessException exception =
        assertThrows(
            BusinessException.class,
            () -> ReportSubmissionPolicy.calculateRevision(Optional.of(report), true));

    assertEquals(ReportErrorCode.STATE_CONFLICT, exception.getErrorCode());
  }

  @Test
  @DisplayName("기존 보고서가 없으면 재제출할 수 없다")
  void resubmissionWithoutHistory() {

    BusinessException exception =
        assertThrows(
            BusinessException.class,
            () -> ReportSubmissionPolicy.calculateRevision(Optional.empty(), true));

    assertEquals(ReportErrorCode.STATE_CONFLICT, exception.getErrorCode());
  }

  @Test
  @DisplayName("제출 회차가 정수 범위를 초과하면 재제출을 거부한다")
  void revisionOverflow() {

    Report report = createReport(Integer.MAX_VALUE);
    report.reject(20L, NOW, "수정이 필요합니다.");

    BusinessException exception =
        assertThrows(
            BusinessException.class,
            () -> ReportSubmissionPolicy.calculateRevision(Optional.of(report), true));

    assertEquals(ReportErrorCode.STATE_CONFLICT, exception.getErrorCode());
  }

  /** 반복해서 사용하는 테스트용 보고서 객체를 생성한다. */
  private Report createReport(int revisionNo) {

    return Report.create(1L, 301L, revisionNo, 10L, "업무를 완료했습니다.", NOW);
  }
}
