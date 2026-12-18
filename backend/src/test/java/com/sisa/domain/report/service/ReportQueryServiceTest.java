package com.sisa.domain.report.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.sisa.domain.report.dto.response.ReportDetailResponse;
import com.sisa.domain.report.dto.response.ReportPageResponse;
import com.sisa.domain.report.dto.response.ReportSummary;
import com.sisa.domain.report.entity.Report;
import com.sisa.domain.report.entity.ReportAttachment;
import com.sisa.domain.report.entity.ReportStatus;
import com.sisa.domain.report.error.ReportErrorCode;
import com.sisa.domain.report.repository.ReportAttachmentRepository;
import com.sisa.domain.report.repository.ReportRepository;
import com.sisa.domain.report.service.ReportQueryAccess.HistoryReadScope;
import com.sisa.domain.report.service.ReportQueryAccess.QueryContext;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.CommonErrorCode;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

/** 업무 보고서 조회 서비스 테스트 (RPT-API-05~07). */
class ReportQueryServiceTest {

  // 테스트에서 공통으로 사용하는 ID
  private static final Long TENANT_ID = 1L;
  private static final Long USER_ID = 101L;
  private static final Long ASSIGNMENT_ID = 301L;
  private static final Long REPORT_ID = 701L;
  private static final Long BRANCH_ID = 501L;

  // 기본 페이지 조회 조건
  private static final PageRequest PAGEABLE = PageRequest.of(0, 20);

  private ReportRepository reportRepository;
  private ReportAttachmentRepository attachmentRepository;
  private ReportQueryAccess queryAccess;
  private ReportQueryService queryService;
  private QueryContext context;

  /** 각 테스트 실행 전에 필요한 객체를 초기화한다. */
  @BeforeEach
  void setUp() {

    // 실제 DB와 권한 검사 구현체 대신 가상 객체를 사용한다.
    reportRepository = mock(ReportRepository.class);
    attachmentRepository = mock(ReportAttachmentRepository.class);
    queryAccess = mock(ReportQueryAccess.class);

    queryService = new ReportQueryService(reportRepository, attachmentRepository, queryAccess);

    // 정상적으로 인증된 사용자 정보를 설정한다.
    context = new QueryContext(TENANT_ID, USER_ID);

    when(queryAccess.requireReader()).thenReturn(context);
  }

  @Test
  @DisplayName("업무 보고 이력을 페이지 단위로 조회한다")
  void getsReportHistory() {
    when(queryAccess.requireHistoryReadAllowed(context, ASSIGNMENT_ID))
        .thenReturn(HistoryReadScope.ALL);

    Report report = createReport();

    when(reportRepository.findAllByTenantIdAndAssignmentIdOrderByRevisionNoDesc(
            TENANT_ID, ASSIGNMENT_ID, PAGEABLE))
        .thenReturn(new PageImpl<>(List.of(report), PAGEABLE, 1));

    // 페이지 정보가 생략되면 기본값을 사용한다.
    ReportPageResponse<ReportSummary> response = queryService.getHistory(ASSIGNMENT_ID, null, null);

    assertThat(response.items()).hasSize(1);
    assertThat(response.items().get(0).id()).isEqualTo("701");
    assertThat(response.page()).isZero();
    assertThat(response.size()).isEqualTo(20);
    assertThat(response.totalElements()).isEqualTo(1L);

    // 보고 이력 조회 권한을 검사했는지 확인한다.
    verify(queryAccess).requireHistoryReadAllowed(context, ASSIGNMENT_ID);

    verify(reportRepository)
        .findAllByTenantIdAndAssignmentIdOrderByRevisionNoDesc(TENANT_ID, ASSIGNMENT_ID, PAGEABLE);
  }

  @Test
  @DisplayName("조회 권한이 없으면 보고 이력을 조회할 수 없다")
  void rejectsForbiddenHistory() {

    doThrow(new BusinessException(ReportErrorCode.FORBIDDEN))
        .when(queryAccess)
        .requireHistoryReadAllowed(context, ASSIGNMENT_ID);

    assertThatThrownBy(() -> queryService.getHistory(ASSIGNMENT_ID, 0, 20))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(ReportErrorCode.FORBIDDEN));

    // 권한 검사가 실패하면 DB를 조회하지 않아야 한다.
    verifyNoInteractions(reportRepository, attachmentRepository);
  }

  @Test
  @DisplayName("보고서 상세 정보와 첨부파일을 조회한다")
  void getsReportDetail() {

    Report report = createReport();
    ReportAttachment attachment = createAttachment();

    when(reportRepository.findByTenantIdAndId(TENANT_ID, REPORT_ID))
        .thenReturn(Optional.of(report));

    when(attachmentRepository.findAllByTenantIdAndAssignmentIdAndReportIdOrderByIdAsc(
            TENANT_ID, ASSIGNMENT_ID, REPORT_ID))
        .thenReturn(List.of(attachment));

    ReportDetailResponse response = queryService.getDetail(REPORT_ID);

    assertThat(response.id()).isEqualTo("701");
    assertThat(response.assignmentId()).isEqualTo("301");
    assertThat(response.memo()).isEqualTo("업무 수행 완료");
    assertThat(response.reviewedBy()).isNull();
    assertThat(response.attachments()).hasSize(1);

    assertThat(response.attachments().get(0).contentUrl())
        .isEqualTo("/api/attachments/801/content");

    // 상세 조회 권한을 검사했는지 확인한다.
    verify(queryAccess).requireReportReadAllowed(context, ASSIGNMENT_ID, REPORT_ID);
  }

  @Test
  @DisplayName("현재 회사에 존재하지 않는 보고서는 조회할 수 없다")
  void rejectsMissingReport() {

    when(reportRepository.findByTenantIdAndId(TENANT_ID, REPORT_ID)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> queryService.getDetail(REPORT_ID))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(ReportErrorCode.NOT_FOUND));

    // 보고서가 없으면 첨부파일을 조회하지 않는다.
    verifyNoInteractions(attachmentRepository);
  }

  @Test
  @DisplayName("권한이 없는 보고서의 상세 조회를 거부한다")
  void rejectsForbiddenDetail() {

    // Mockito 반환값 설정 전에 보고서 객체를 미리 생성한다.
    Report report = createReport();

    when(reportRepository.findByTenantIdAndId(TENANT_ID, REPORT_ID))
        .thenReturn(Optional.of(report));

    doThrow(new BusinessException(ReportErrorCode.FORBIDDEN))
        .when(queryAccess)
        .requireReportReadAllowed(context, ASSIGNMENT_ID, REPORT_ID);

    assertThatThrownBy(() -> queryService.getDetail(REPORT_ID))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(ReportErrorCode.FORBIDDEN));

    // 권한 검사 실패 시 첨부파일 정보가 조회되지 않아야 한다.
    verifyNoInteractions(attachmentRepository);
  }

  @Test
  @DisplayName("검토 가능한 업무의 승인 대기 보고서를 조회한다")
  void getsReviewQueue() {

    // Mockito 반환값 설정 전에 보고서 객체를 미리 생성한다.
    Report report = createReport();

    List<Long> assignmentIds = List.of(ASSIGNMENT_ID);

    when(queryAccess.findReviewableAssignmentIds(context, BRANCH_ID)).thenReturn(assignmentIds);

    when(reportRepository.findReviewQueue(
            TENANT_ID, assignmentIds, ReportStatus.SUBMITTED, USER_ID, PAGEABLE))
        .thenReturn(new PageImpl<>(List.of(report), PAGEABLE, 1));

    ReportPageResponse<ReportSummary> response = queryService.getReviewQueue(BRANCH_ID, 0, 20);

    assertThat(response.items()).hasSize(1);
    assertThat(response.totalElements()).isEqualTo(1L);
    assertThat(response.items().get(0).status()).isEqualTo(ReportStatus.SUBMITTED);

    // 지점 필터와 검토 권한 범위를 확인한다.
    verify(queryAccess).findReviewableAssignmentIds(context, BRANCH_ID);

    // 본인이 작성한 보고서를 제외하기 위해 검토자 ID도 전달한다.
    verify(reportRepository)
        .findReviewQueue(TENANT_ID, assignmentIds, ReportStatus.SUBMITTED, USER_ID, PAGEABLE);
  }

  @Test
  @DisplayName("검토 가능한 업무가 없으면 빈 페이지를 반환한다")
  void returnsEmptyReviewQueue() {

    when(queryAccess.findReviewableAssignmentIds(context, null)).thenReturn(List.of());

    ReportPageResponse<ReportSummary> response = queryService.getReviewQueue(null, null, null);

    assertThat(response.items()).isEmpty();
    assertThat(response.totalElements()).isZero();
    assertThat(response.totalPages()).isZero();
    assertThat(response.page()).isZero();
    assertThat(response.size()).isEqualTo(20);

    // 빈 ID 목록을 Repository에 전달하지 않는다.
    verifyNoInteractions(reportRepository, attachmentRepository);
  }

  @Test
  @DisplayName("검토 권한 조회 결과가 비정상적이면 접근을 거부한다")
  void rejectsInvalidReviewAccess() {

    when(queryAccess.findReviewableAssignmentIds(context, null)).thenReturn(null);

    assertThatThrownBy(() -> queryService.getReviewQueue(null, 0, 20))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(ReportErrorCode.FORBIDDEN));

    verifyNoInteractions(reportRepository, attachmentRepository);
  }

  @Test
  @DisplayName("유효하지 않은 인증 정보로는 조회할 수 없다")
  void rejectsInvalidContext() {

    // 회사 정보가 없는 잘못된 인증 상태를 설정한다.
    when(queryAccess.requireReader()).thenReturn(new QueryContext(null, USER_ID));

    assertThatThrownBy(() -> queryService.getDetail(REPORT_ID))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(ReportErrorCode.FORBIDDEN));

    verifyNoInteractions(reportRepository, attachmentRepository);
  }

  @Test
  @DisplayName("잘못된 ID로는 보고서를 조회할 수 없다")
  void rejectsInvalidId() {

    assertThatThrownBy(() -> queryService.getDetail(0L))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(CommonErrorCode.VALIDATION_FAILED));

    verifyNoInteractions(reportRepository, attachmentRepository);
  }

  @Test
  @DisplayName("음수 페이지 번호를 거부한다")
  void rejectsInvalidPage() {

    assertThatThrownBy(() -> queryService.getHistory(ASSIGNMENT_ID, -1, 20))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(CommonErrorCode.VALIDATION_FAILED));

    verifyNoInteractions(reportRepository, attachmentRepository);
  }

  @Test
  @DisplayName("최대 페이지 크기를 초과한 요청을 거부한다")
  void rejectsOversizedPage() {

    assertThatThrownBy(() -> queryService.getHistory(ASSIGNMENT_ID, 0, 101))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(CommonErrorCode.VALIDATION_FAILED));

    verifyNoInteractions(reportRepository, attachmentRepository);
  }

  /** 테스트에 사용할 가상의 보고서 엔티티를 생성한다. */
  private Report createReport() {

    Report report = mock(Report.class);

    when(report.getId()).thenReturn(REPORT_ID);
    when(report.getTenantId()).thenReturn(TENANT_ID);
    when(report.getAssignmentId()).thenReturn(ASSIGNMENT_ID);
    when(report.getRevisionNo()).thenReturn(1);

    // 현재 검토자와 다른 사용자가 제출한 보고서이다.
    when(report.getSubmittedBy()).thenReturn(201L);

    when(report.getMemo()).thenReturn("업무 수행 완료");
    when(report.getStatus()).thenReturn(ReportStatus.SUBMITTED);

    when(report.getSubmittedAt()).thenReturn(LocalDateTime.of(2026, 12, 15, 0, 0));

    when(report.getVersion()).thenReturn(0L);

    // Mockito의 기본 반환값 문제를 방지한다.
    when(report.getReviewedBy()).thenReturn(null);
    when(report.getReviewedAt()).thenReturn(null);
    when(report.getRejectionReason()).thenReturn(null);

    return report;
  }

  /** 테스트에 사용할 가상의 첨부파일 엔티티를 생성한다. */
  private ReportAttachment createAttachment() {

    ReportAttachment attachment = mock(ReportAttachment.class);

    when(attachment.getId()).thenReturn(801L);
    when(attachment.getOriginalName()).thenReturn("work_photo.jpg");
    when(attachment.getContentType()).thenReturn("image/jpeg");
    when(attachment.getSizeBytes()).thenReturn(102400L);

    return attachment;
  }
}
