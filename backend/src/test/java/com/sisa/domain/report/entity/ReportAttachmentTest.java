package com.sisa.domain.report.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** 업무 보고서 첨부파일의 생성 및 상태 변경 테스트. */
class ReportAttachmentTest {

  // 테스트에서 사용할 기준 시간
  private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 11, 10, 0);

  // 임시 첨부파일의 만료 시간
  private static final LocalDateTime EXPIRES_AT = NOW.plusHours(1);

  /** 테스트용 임시 첨부파일을 생성한다. */
  private ReportAttachment createAttachment() {

    return ReportAttachment.createStaged(
        1L, 10L, 100L, "reports/test-image.jpg", "image.jpg", "image/jpeg", 1024L, EXPIRES_AT);
  }

  /** DB에 저장된 상황을 가정한 테스트용 보고서를 생성한다. */
  private Report createReport(Long tenantId, Long assignmentId) {

    Report report = Report.create(tenantId, assignmentId, 1, 100L, "업무 수행 완료", NOW);

    // DB에서 ID가 발급된 상황을 테스트 환경에서 재현한다.
    ReflectionTestUtils.setField(report, "id", 1000L);

    return report;
  }

  @Test
  @DisplayName("첨부파일 생성 시 임시 저장 상태가 된다")
  void createStagedAttachmentSuccessfully() {

    ReportAttachment attachment = createAttachment();

    // 초기 상태 및 첨부파일 정보 확인
    assertEquals(ReportAttachmentStatus.STAGED, attachment.getStatus());

    assertEquals(1L, attachment.getTenantId());
    assertEquals(10L, attachment.getAssignmentId());
    assertEquals(100L, attachment.getUploadedBy());
    assertEquals("reports/test-image.jpg", attachment.getStorageKey());
    assertEquals("image.jpg", attachment.getOriginalName());
    assertEquals("image/jpeg", attachment.getContentType());
    assertEquals(1024L, attachment.getSizeBytes());
    assertEquals(EXPIRES_AT, attachment.getExpiresAt());

    // 임시 저장 상태에서는 보고서 ID가 존재하지 않는다.
    assertNull(attachment.getReportId());
    assertTrue(attachment.isStaged());
    assertFalse(attachment.isAttached());
  }

  @Test
  @DisplayName("크기가 0인 파일은 등록할 수 없다")
  void cannotCreateEmptyAttachment() {

    assertThrows(
        IllegalArgumentException.class,
        () ->
            ReportAttachment.createStaged(
                1L, 10L, 100L, "reports/test.jpg", "test.jpg", "image/jpeg", 0L, EXPIRES_AT));
  }

  @Test
  @DisplayName("파일 크기는 음수일 수 없다")
  void cannotCreateNegativeSizeAttachment() {

    assertThrows(
        IllegalArgumentException.class,
        () ->
            ReportAttachment.createStaged(
                1L, 10L, 100L, "reports/test.jpg", "test.jpg", "image/jpeg", -1L, EXPIRES_AT));
  }

  @Test
  @DisplayName("만료 시간 이전의 첨부파일은 유효하다")
  void attachmentIsNotExpiredBeforeExpiry() {

    ReportAttachment attachment = createAttachment();

    assertFalse(attachment.isExpired(NOW));
  }

  @Test
  @DisplayName("만료 시간에 도달하면 첨부파일은 만료된다")
  void attachmentExpiresAtExpiryTime() {

    ReportAttachment attachment = createAttachment();

    assertTrue(attachment.isExpired(EXPIRES_AT));
  }

  @Test
  @DisplayName("만료 시간이 지나면 첨부파일은 만료된다")
  void attachmentIsExpiredAfterExpiry() {

    ReportAttachment attachment = createAttachment();

    assertTrue(attachment.isExpired(EXPIRES_AT.plusMinutes(1)));
  }

  @Test
  @DisplayName("임시 첨부파일을 보고서에 연결할 수 있다")
  void attachToReportSuccessfully() {

    ReportAttachment attachment = createAttachment();
    Report report = createReport(1L, 10L);

    // 첨부파일을 보고서에 연결한다.
    attachment.attachTo(report, NOW);

    assertEquals(ReportAttachmentStatus.ATTACHED, attachment.getStatus());

    assertEquals(1000L, attachment.getReportId());

    // 연결된 첨부파일은 임시 파일 만료 대상에서 제외된다.
    assertNull(attachment.getExpiresAt());
    assertTrue(attachment.isAttached());
    assertFalse(attachment.isStaged());

    assertFalse(attachment.isExpired(EXPIRES_AT.plusDays(1)));
  }

  @Test
  @DisplayName("만료된 첨부파일은 보고서에 연결할 수 없다")
  void cannotAttachExpiredAttachment() {

    ReportAttachment attachment = createAttachment();
    Report report = createReport(1L, 10L);

    assertThrows(
        IllegalStateException.class, () -> attachment.attachTo(report, EXPIRES_AT.plusMinutes(1)));

    // 연결 실패 후 기존 상태를 유지한다.
    assertTrue(attachment.isStaged());
    assertNull(attachment.getReportId());
  }

  @Test
  @DisplayName("다른 회사의 보고서에는 연결할 수 없다")
  void cannotAttachToDifferentTenant() {

    ReportAttachment attachment = createAttachment();

    // 다른 회사에 소속된 보고서
    Report report = createReport(2L, 10L);

    assertThrows(IllegalArgumentException.class, () -> attachment.attachTo(report, NOW));

    assertTrue(attachment.isStaged());
    assertNull(attachment.getReportId());
  }

  @Test
  @DisplayName("다른 업무의 보고서에는 연결할 수 없다")
  void cannotAttachToDifferentAssignment() {

    ReportAttachment attachment = createAttachment();

    // 다른 업무에 대한 보고서
    Report report = createReport(1L, 20L);

    assertThrows(IllegalArgumentException.class, () -> attachment.attachTo(report, NOW));

    assertTrue(attachment.isStaged());
    assertNull(attachment.getReportId());
  }

  @Test
  @DisplayName("이미 연결된 첨부파일은 다시 연결할 수 없다")
  void cannotAttachAlreadyAttachedFile() {

    ReportAttachment attachment = createAttachment();
    Report report = createReport(1L, 10L);

    attachment.attachTo(report, NOW);

    // 동일한 첨부파일의 중복 연결 방지
    assertThrows(IllegalStateException.class, () -> attachment.attachTo(report, NOW));

    assertTrue(attachment.isAttached());
    assertEquals(1000L, attachment.getReportId());
  }

  @Test
  @DisplayName("ID가 발급되지 않은 보고서에는 연결할 수 없다")
  void cannotAttachToUnsavedReport() {

    ReportAttachment attachment = createAttachment();

    // DB에 저장되지 않아 ID가 없는 보고서
    Report report = Report.create(1L, 10L, 1, 100L, "업무 수행 완료", NOW);

    assertThrows(NullPointerException.class, () -> attachment.attachTo(report, NOW));

    assertTrue(attachment.isStaged());
    assertNull(attachment.getReportId());
  }
}
