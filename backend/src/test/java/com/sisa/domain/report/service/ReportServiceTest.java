package com.sisa.domain.report.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.notification.service.NotificationCreationService;
import com.sisa.domain.report.dto.request.ReportSubmitRequest;
import com.sisa.domain.report.dto.response.ReportSubmitResponse;
import com.sisa.domain.report.entity.Report;
import com.sisa.domain.report.entity.ReportAttachment;
import com.sisa.domain.report.entity.ReportStatus;
import com.sisa.domain.report.error.ReportErrorCode;
import com.sisa.domain.report.repository.ReportAttachmentRepository;
import com.sisa.domain.report.repository.ReportRepository;
import com.sisa.domain.report.service.ReportSubmissionAccess.SubmissionContext;
import com.sisa.domain.report.service.ReportSubmissionAccess.SubmissionState;
import com.sisa.domain.task.entity.TaskAssignment;
import com.sisa.domain.task.repository.TaskAssignmentRepository;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.CommonErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;

/** 업무 보고서 제출 Service 단위 테스트 (RPT-API-04). */
class ReportServiceTest {

  // 테스트에 사용하는 회사, 사용자 및 업무 배정 ID
  private static final Long TENANT_ID = 1L;
  private static final Long USER_ID = 10L;
  private static final Long ASSIGNMENT_ID = 301L;
  private static final Long BRANCH_ID = 501L;

  // 테스트 실행 시간에 영향을 받지 않도록 시각을 고정한다.
  private static final Instant NOW = Instant.parse("2026-12-14T01:00:00Z");

  private static final LocalDateTime NOW_UTC = LocalDateTime.ofInstant(NOW, ZoneOffset.UTC);

  private ReportRepository reportRepository;
  private ReportAttachmentRepository attachmentRepository;
  private ReportSubmissionAccess submissionAccess;
  private ReportService reportService;
  private TaskAssignmentRepository taskAssignmentRepository;
  private NotificationCreationService notificationCreationService;

  /** 각 테스트 실행 전에 독립적인 테스트 객체를 생성한다. */
  @BeforeEach
  void setUp() {

    reportRepository = mock(ReportRepository.class);
    attachmentRepository = mock(ReportAttachmentRepository.class);
    submissionAccess = mock(ReportSubmissionAccess.class);
    taskAssignmentRepository = mock(TaskAssignmentRepository.class);
    notificationCreationService = mock(NotificationCreationService.class);

    TaskAssignment assignment = mock(TaskAssignment.class);
    when(assignment.getBranchId()).thenReturn(BRANCH_ID);
    when(taskAssignmentRepository.findByTenantIdAndId(TENANT_ID, ASSIGNMENT_ID))
        .thenReturn(Optional.of(assignment));

    reportService =
        new ReportService(
            reportRepository,
            attachmentRepository,
            submissionAccess,
            Clock.fixed(NOW, ZoneOffset.UTC),
            taskAssignmentRepository,
            notificationCreationService);
  }

  @Test
  @DisplayName("정상적으로 보고서를 최초 제출한다")
  void submitSuccessfully() {

    SubmissionContext context = createContext(SubmissionState.ASSIGNED);

    ReportAttachment attachment = createAttachment(USER_ID, NOW_UTC.plusHours(1));

    mockAssignment(context);
    mockLatestReport(Optional.empty());
    mockAttachment(801L, attachment);
    mockReportSave();

    ReportSubmitResponse response =
        reportService.submit(ASSIGNMENT_ID, createRequest(List.of("801"), 1L));

    // 보고서 응답 정보를 검사한다.
    assertEquals("701", response.id());
    assertEquals("301", response.assignmentId());
    assertEquals(1, response.revisionNo());
    assertEquals(ReportStatus.SUBMITTED, response.status());
    assertEquals("IN_REVIEW", response.assignmentStatus());
    assertEquals(0L, response.version());
    assertEquals(NOW, response.submittedAt());

    // 첨부파일이 새 보고서에 연결되었는지 검사한다.
    assertTrue(attachment.isAttached());
    assertEquals(701L, attachment.getReportId());

    // 업무 배정 상태 변경이 호출되었는지 확인한다.
    verify(submissionAccess).markInReview(context);
    verify(reportRepository).flush();
    verify(notificationCreationService)
        .notifyReportSubmitted(TENANT_ID, BRANCH_ID, ASSIGNMENT_ID, 701L, USER_ID);
  }

  @Test
  @DisplayName("반려된 보고서를 재제출하면 새 회차가 생성된다")
  void resubmitSuccessfully() {

    SubmissionContext context = createContext(SubmissionState.REJECTED);

    Report previousReport =
        Report.create(TENANT_ID, ASSIGNMENT_ID, 1, USER_ID, "이전 보고서", NOW_UTC.minusDays(1));

    previousReport.reject(20L, NOW_UTC.minusHours(1), "사진 수정 필요");

    mockAssignment(context);
    mockLatestReport(Optional.of(previousReport));

    mockAttachment(801L, createAttachment(USER_ID, NOW_UTC.plusHours(1)));

    mockReportSave();

    ReportSubmitResponse response =
        reportService.submit(ASSIGNMENT_ID, createRequest(List.of("801"), 1L));

    // 새 보고서는 2회차로 생성된다.
    assertEquals(2, response.revisionNo());

    // 기존 반려 보고서는 수정되지 않는다.
    assertEquals(ReportStatus.REJECTED, previousReport.getStatus());

    verify(submissionAccess).markInReview(context);
    verify(notificationCreationService)
        .notifyReportSubmitted(TENANT_ID, BRANCH_ID, ASSIGNMENT_ID, 701L, USER_ID);
  }

  @Test
  @DisplayName("업무 배정 버전이 일치하지 않으면 제출을 거부한다")
  void assignmentVersionConflict() {

    mockAssignment(createContext(SubmissionState.ASSIGNED));

    BusinessException exception =
        assertThrows(
            BusinessException.class,
            () -> reportService.submit(ASSIGNMENT_ID, createRequest(List.of("801"), 2L)));

    assertEquals(ReportErrorCode.STATE_CONFLICT, exception.getErrorCode());

    verifyNoInteractions(reportRepository, attachmentRepository);

    verify(submissionAccess, never()).markInReview(any());
    verifyNoInteractions(taskAssignmentRepository, notificationCreationService);
  }

  @Test
  @DisplayName("중복된 첨부파일 ID가 있으면 제출을 거부한다")
  void duplicateAttachmentIds() {

    BusinessException exception =
        assertThrows(
            BusinessException.class,
            () -> reportService.submit(ASSIGNMENT_ID, createRequest(List.of("801", "801"), 1L)));

    assertEquals(CommonErrorCode.VALIDATION_FAILED, exception.getErrorCode());

    // 입력값이 잘못되었으므로 DB 및 연동 기능을 호출하지 않는다.
    verifyNoInteractions(reportRepository, attachmentRepository, submissionAccess);
    verifyNoInteractions(taskAssignmentRepository, notificationCreationService);
  }

  @Test
  @DisplayName("다른 사용자가 업로드한 첨부파일은 사용할 수 없다")
  void attachmentOwnerMismatch() {

    mockAssignment(createContext(SubmissionState.ASSIGNED));

    mockLatestReport(Optional.empty());

    // 현재 사용자가 아닌 다른 사용자의 첨부파일을 생성한다.
    mockAttachment(801L, createAttachment(99L, NOW_UTC.plusHours(1)));

    BusinessException exception =
        assertThrows(
            BusinessException.class,
            () -> reportService.submit(ASSIGNMENT_ID, createRequest(List.of("801"), 1L)));

    assertEquals(ReportErrorCode.FORBIDDEN, exception.getErrorCode());

    verify(reportRepository, never()).saveAndFlush(any(Report.class));

    verify(submissionAccess, never()).markInReview(any());
  }

  @Test
  @DisplayName("만료된 첨부파일은 사용할 수 없다")
  void expiredAttachment() {

    mockAssignment(createContext(SubmissionState.ASSIGNED));

    mockLatestReport(Optional.empty());

    // 만료 시각이 현재 시각과 같으면 만료된 것으로 처리한다.
    mockAttachment(801L, createAttachment(USER_ID, NOW_UTC));

    BusinessException exception =
        assertThrows(
            BusinessException.class,
            () -> reportService.submit(ASSIGNMENT_ID, createRequest(List.of("801"), 1L)));

    assertEquals(ReportErrorCode.ATTACHMENT_CONFLICT, exception.getErrorCode());

    verify(reportRepository, never()).saveAndFlush(any(Report.class));

    verify(submissionAccess, never()).markInReview(any());
  }

  @Test
  @DisplayName("존재하지 않는 첨부파일은 사용할 수 없다")
  void attachmentNotFound() {

    mockAssignment(createContext(SubmissionState.ASSIGNED));

    mockLatestReport(Optional.empty());

    when(attachmentRepository.findForUpdateByTenantIdAndId(TENANT_ID, 801L))
        .thenReturn(Optional.empty());

    BusinessException exception =
        assertThrows(
            BusinessException.class,
            () -> reportService.submit(ASSIGNMENT_ID, createRequest(List.of("801"), 1L)));

    assertEquals(ReportErrorCode.NOT_FOUND, exception.getErrorCode());

    verify(reportRepository, never()).saveAndFlush(any(Report.class));
  }

  @Test
  @DisplayName("첨부파일은 ID 오름차순으로 잠금 조회한다")
  void lockAttachmentsInOrder() {

    SubmissionContext context = createContext(SubmissionState.ASSIGNED);

    mockAssignment(context);
    mockLatestReport(Optional.empty());

    mockAttachment(801L, createAttachment(USER_ID, NOW_UTC.plusHours(1)));

    mockAttachment(802L, createAttachment(USER_ID, NOW_UTC.plusHours(1)));

    mockReportSave();

    // 첨부파일 ID를 역순으로 전달한다.
    reportService.submit(ASSIGNMENT_ID, createRequest(List.of("802", "801"), 1L));

    // Mockito를 이용해 메서드 호출 순서를 검증한다.
    InOrder order =
        inOrder(
            submissionAccess,
            reportRepository,
            attachmentRepository,
            taskAssignmentRepository,
            notificationCreationService);

    order.verify(submissionAccess).lockForSubmission(ASSIGNMENT_ID);

    order
        .verify(reportRepository)
        .findFirstForUpdateByTenantIdAndAssignmentIdOrderByRevisionNoDesc(TENANT_ID, ASSIGNMENT_ID);

    order.verify(attachmentRepository).findForUpdateByTenantIdAndId(TENANT_ID, 801L);

    order.verify(attachmentRepository).findForUpdateByTenantIdAndId(TENANT_ID, 802L);

    order.verify(reportRepository).saveAndFlush(any(Report.class));

    order.verify(submissionAccess).markInReview(context);

    order.verify(reportRepository).flush();
    order.verify(taskAssignmentRepository).findByTenantIdAndId(TENANT_ID, ASSIGNMENT_ID);
    order
        .verify(notificationCreationService)
        .notifyReportSubmitted(TENANT_ID, BRANCH_ID, ASSIGNMENT_ID, 701L, USER_ID);
  }

  @Test
  void nullSubmissionContextIsRejected() {
    assertInvalidContext(null, ReportErrorCode.FORBIDDEN);
  }

  @Test
  void invalidContextTenantIsRejected() {
    assertInvalidContext(
        new SubmissionContext(0L, USER_ID, ASSIGNMENT_ID, 1L, SubmissionState.ASSIGNED),
        ReportErrorCode.FORBIDDEN);
  }

  @Test
  void invalidContextUserIsRejected() {
    assertInvalidContext(
        new SubmissionContext(TENANT_ID, null, ASSIGNMENT_ID, 1L, SubmissionState.ASSIGNED),
        ReportErrorCode.FORBIDDEN);
  }

  @Test
  void mismatchedContextAssignmentIsRejected() {
    assertInvalidContext(
        new SubmissionContext(TENANT_ID, USER_ID, 999L, 1L, SubmissionState.ASSIGNED),
        ReportErrorCode.NOT_FOUND);
  }

  @Test
  void nullContextStateIsRejected() {
    assertInvalidContext(
        new SubmissionContext(TENANT_ID, USER_ID, ASSIGNMENT_ID, 1L, null),
        ReportErrorCode.FORBIDDEN);
  }

  @Test
  void negativeContextVersionIsRejected() {
    assertInvalidContext(
        new SubmissionContext(TENANT_ID, USER_ID, ASSIGNMENT_ID, -1L, SubmissionState.ASSIGNED),
        ReportErrorCode.FORBIDDEN);
  }

  @Test
  void crossTenantAttachmentIsRejected() {
    ReportAttachment attachment = createAttachment(USER_ID, NOW_UTC.plusHours(1));
    ReflectionTestUtils.setField(attachment, "tenantId", 999L);
    assertInvalidAttachment(attachment, ReportErrorCode.NOT_FOUND);
  }

  @Test
  void differentAssignmentAttachmentIsRejected() {
    ReportAttachment attachment = createAttachment(USER_ID, NOW_UTC.plusHours(1));
    ReflectionTestUtils.setField(attachment, "assignmentId", 999L);
    assertInvalidAttachment(attachment, ReportErrorCode.ATTACHMENT_CONFLICT);
  }

  @Test
  void stagedFileWithReportIdIsRejected() {
    ReportAttachment attachment = createAttachment(USER_ID, NOW_UTC.plusHours(1));
    ReflectionTestUtils.setField(attachment, "reportId", 700L);
    assertInvalidAttachment(attachment, ReportErrorCode.ATTACHMENT_CONFLICT);
  }

  @Test
  void stagedFileWithoutExpiryIsRejected() {
    ReportAttachment attachment = createAttachment(USER_ID, NOW_UTC.plusHours(1));
    ReflectionTestUtils.setField(attachment, "expiresAt", null);
    assertInvalidAttachment(attachment, ReportErrorCode.ATTACHMENT_CONFLICT);
  }

  @Test
  void attachedFileCannotBeReused() {
    ReportAttachment attachment = createAttachment(USER_ID, NOW_UTC.plusHours(1));
    Report previous = Report.create(TENANT_ID, ASSIGNMENT_ID, 1, USER_ID, "previous", NOW_UTC);
    ReflectionTestUtils.setField(previous, "id", 700L);
    attachment.attachTo(previous, NOW_UTC);

    assertInvalidAttachment(attachment, ReportErrorCode.ATTACHMENT_CONFLICT);

    assertEquals(700L, attachment.getReportId());
    assertTrue(attachment.isAttached());
  }

  @Test
  void invalidLaterAttachmentPreventsAllWrites() {
    mockAssignment(createContext(SubmissionState.ASSIGNED));
    mockLatestReport(Optional.empty());

    ReportAttachment first = createAttachment(USER_ID, NOW_UTC.plusHours(1));
    mockAttachment(801L, first);
    mockAttachment(802L, createAttachment(99L, NOW_UTC.plusHours(1)));

    BusinessException exception =
        assertThrows(
            BusinessException.class,
            () -> reportService.submit(ASSIGNMENT_ID, createRequest(List.of("801", "802"), 1L)));

    assertEquals(ReportErrorCode.FORBIDDEN, exception.getErrorCode());
    assertTrue(first.isStaged());
    assertNull(first.getReportId());
    verify(reportRepository, never()).saveAndFlush(any(Report.class));
    verify(reportRepository, never()).flush();
    verify(submissionAccess, never()).markInReview(any());
    verifyNoInteractions(taskAssignmentRepository, notificationCreationService);
  }

  @Test
  void largeAssignmentVersionIsAccepted() {
    SubmissionContext context =
        new SubmissionContext(TENANT_ID, USER_ID, ASSIGNMENT_ID, 1000L, SubmissionState.ASSIGNED);

    mockAssignment(context);
    mockLatestReport(Optional.empty());
    mockAttachment(801L, createAttachment(USER_ID, NOW_UTC.plusHours(1)));
    mockReportSave();

    ReportSubmitResponse response =
        reportService.submit(ASSIGNMENT_ID, createRequest(List.of("801"), 1000L));

    assertEquals("IN_REVIEW", response.assignmentStatus());
    verify(submissionAccess).markInReview(context);
    verify(reportRepository).flush();
  }

  @Test
  void transitionFailureIsPropagated() {
    SubmissionContext context = createContext(SubmissionState.ASSIGNED);
    mockAssignment(context);
    mockLatestReport(Optional.empty());
    mockAttachment(801L, createAttachment(USER_ID, NOW_UTC.plusHours(1)));
    mockReportSave();

    BusinessException failure = new BusinessException(ReportErrorCode.STATE_CONFLICT);
    doThrow(failure).when(submissionAccess).markInReview(context);

    assertSame(
        failure,
        assertThrows(
            BusinessException.class,
            () -> reportService.submit(ASSIGNMENT_ID, createRequest(List.of("801"), 1L))));

    verify(reportRepository).saveAndFlush(any(Report.class));
    verify(submissionAccess).markInReview(context);
    verify(reportRepository, never()).flush();
    verifyNoInteractions(taskAssignmentRepository, notificationCreationService);
  }

  @Test
  void submissionAuthorizationFailurePrecedesRepositoryAccess() {
    BusinessException failure = new BusinessException(ReportErrorCode.FORBIDDEN);
    when(submissionAccess.lockForSubmission(ASSIGNMENT_ID)).thenThrow(failure);

    assertSame(
        failure,
        assertThrows(
            BusinessException.class,
            () -> reportService.submit(ASSIGNMENT_ID, createRequest(List.of("801"), 1L))));

    verifyNoInteractions(reportRepository, attachmentRepository);
    verify(submissionAccess, never()).markInReview(any());
    verifyNoInteractions(taskAssignmentRepository, notificationCreationService);
  }

  private void assertInvalidContext(SubmissionContext context, ReportErrorCode expected) {
    mockAssignment(context);

    BusinessException exception =
        assertThrows(
            BusinessException.class,
            () -> reportService.submit(ASSIGNMENT_ID, createRequest(List.of("801"), 1L)));

    assertEquals(expected, exception.getErrorCode());
    verifyNoInteractions(reportRepository, attachmentRepository);
    verify(submissionAccess, never()).markInReview(any());
    verifyNoInteractions(taskAssignmentRepository, notificationCreationService);
  }

  private void assertInvalidAttachment(ReportAttachment attachment, ReportErrorCode expected) {
    mockAssignment(createContext(SubmissionState.ASSIGNED));
    mockLatestReport(Optional.empty());
    mockAttachment(801L, attachment);

    BusinessException exception =
        assertThrows(
            BusinessException.class,
            () -> reportService.submit(ASSIGNMENT_ID, createRequest(List.of("801"), 1L)));

    assertEquals(expected, exception.getErrorCode());
    verify(reportRepository, never()).saveAndFlush(any(Report.class));
    verify(reportRepository, never()).flush();
    verify(submissionAccess, never()).markInReview(any());
    verifyNoInteractions(taskAssignmentRepository, notificationCreationService);
  }

  // 아래는 여러 테스트에서 공통으로 사용하는 보조 메서드다.

  /** 테스트용 업무 배정 정보를 생성한다. */
  private SubmissionContext createContext(SubmissionState state) {

    return new SubmissionContext(TENANT_ID, USER_ID, ASSIGNMENT_ID, 1L, state);
  }

  /** 테스트용 보고서 제출 요청을 생성한다. */
  private ReportSubmitRequest createRequest(List<String> attachmentIds, Long version) {

    return new ReportSubmitRequest("업무를 완료했습니다.", attachmentIds, version);
  }

  /** 테스트용 임시 첨부파일을 생성한다. */
  private ReportAttachment createAttachment(Long uploadedBy, LocalDateTime expiresAt) {

    return ReportAttachment.createStaged(
        TENANT_ID,
        ASSIGNMENT_ID,
        uploadedBy,
        "test-storage-key",
        "photo.jpg",
        "image/jpeg",
        1024L,
        expiresAt);
  }

  /** 업무 배정 조회 결과를 설정한다. */
  private void mockAssignment(SubmissionContext context) {

    when(submissionAccess.lockForSubmission(ASSIGNMENT_ID)).thenReturn(context);
  }

  /** 최신 보고서 조회 결과를 설정한다. */
  private void mockLatestReport(Optional<Report> report) {

    when(reportRepository.findFirstForUpdateByTenantIdAndAssignmentIdOrderByRevisionNoDesc(
            TENANT_ID, ASSIGNMENT_ID))
        .thenReturn(report);
  }

  /** 첨부파일 조회 결과를 설정한다. */
  private void mockAttachment(Long attachmentId, ReportAttachment attachment) {

    when(attachmentRepository.findForUpdateByTenantIdAndId(TENANT_ID, attachmentId))
        .thenReturn(Optional.of(attachment));
  }

  /** 실제 DB 대신 보고서 ID와 버전이 발급되는 상황을 재현한다. */
  private void mockReportSave() {

    when(reportRepository.saveAndFlush(any(Report.class)))
        .thenAnswer(
            invocation -> {
              Report report = invocation.getArgument(0);

              ReflectionTestUtils.setField(report, "id", 701L);

              ReflectionTestUtils.setField(report, "version", 0L);

              return report;
            });
  }
}
