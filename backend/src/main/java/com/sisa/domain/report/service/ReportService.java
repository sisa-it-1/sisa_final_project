package com.sisa.domain.report.service;

import com.sisa.domain.notification.service.NotificationCreationService;
import com.sisa.domain.report.dto.request.ReportSubmitRequest;
import com.sisa.domain.report.dto.response.ReportSubmitResponse;
import com.sisa.domain.report.entity.Report;
import com.sisa.domain.report.entity.ReportAttachment;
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
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;

/** 업무 보고서의 제출 및 재제출을 처리하는 Service. */
@RequiredArgsConstructor
public class ReportService {

  private final ReportRepository reportRepository;
  private final ReportAttachmentRepository reportAttachmentRepository;
  private final ReportSubmissionAccess submissionAccess;
  private final Clock clock;
  private final TaskAssignmentRepository taskAssignmentRepository;
  private final NotificationCreationService notificationCreationService;

  /** 업무 보고서를 제출하거나 재제출한다. */
  @Transactional
  public ReportSubmitResponse submit(Long assignmentId, ReportSubmitRequest request) {

    // 요청에 필요한 기본 데이터가 존재하는지 확인한다.
    validateRequest(assignmentId, request);

    // 첨부파일 ID의 중복 및 범위를 검사하고 정렬한다.
    List<Long> attachmentIds =
        ReportSubmissionPolicy.validateAttachmentIds(request.attachmentIds());

    // 현재 사용자의 권한을 확인하고 업무 배정 잠금을 획득한다.
    SubmissionContext context = submissionAccess.lockForSubmission(assignmentId);

    validateSubmissionContext(context, assignmentId);

    // 사용자가 조회한 배정 버전과 현재 DB 버전을 비교한다.
    if (context.version() != request.assignmentVersion()) {
      throw new BusinessException(ReportErrorCode.STATE_CONFLICT);
    }

    Long tenantId = context.tenantId();
    Long userId = context.userId();

    // 반려된 업무인지 확인하여 재제출 여부를 결정한다.
    boolean resubmission = context.state() == SubmissionState.REJECTED;

    // 기존 최신 보고서를 조회하면서 잠금을 획득한다.
    Optional<Report> latestReport =
        reportRepository.findFirstForUpdateByTenantIdAndAssignmentIdOrderByRevisionNoDesc(
            tenantId, assignmentId);

    // 최초 제출 또는 재제출 회차를 계산한다.
    int revisionNo = ReportSubmissionPolicy.calculateRevision(latestReport, resubmission);

    // 첨부파일을 ID 오름차순으로 조회하고 잠근다.
    List<ReportAttachment> attachments = new ArrayList<>();

    for (Long attachmentId : attachmentIds) {

      ReportAttachment attachment =
          reportAttachmentRepository
              .findForUpdateByTenantIdAndId(tenantId, attachmentId)
              .orElseThrow(() -> new BusinessException(ReportErrorCode.NOT_FOUND));

      attachments.add(attachment);
    }

    // 잠금 획득 이후 현재 UTC 시각을 계산한다.
    LocalDateTime now =
        LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);

    // 모든 첨부파일의 소유권과 상태를 검사한다.
    for (ReportAttachment attachment : attachments) {
      validateAttachment(attachment, tenantId, assignmentId, userId, now);
    }

    // 새로운 보고서 객체를 생성한다.
    Report report = Report.create(tenantId, assignmentId, revisionNo, userId, request.memo(), now);

    // 보고서를 저장하고 DB에서 보고서 ID를 발급받는다.
    Report savedReport = reportRepository.saveAndFlush(report);

    // 임시 첨부파일을 제출된 보고서에 연결한다.
    for (ReportAttachment attachment : attachments) {
      attachment.attachTo(savedReport, now);
    }

    // 업무 배정 상태를 검토 대기 상태로 변경한다.
    submissionAccess.markInReview(context);

    // 변경사항을 DB에 반영하고 제약조건 오류를 확인한다.
    reportRepository.flush();

    // 잠금이 유지된 업무 배정에서 대상 지점을 조회하고 제출 알림을 저장한다.
    TaskAssignment assignment =
        taskAssignmentRepository
            .findByTenantIdAndId(tenantId, assignmentId)
            .orElseThrow(() -> new BusinessException(ReportErrorCode.NOT_FOUND));

    notificationCreationService.notifyReportSubmitted(
        tenantId, assignment.getBranchId(), assignmentId, savedReport.getId(), userId);

    // 보고서 제출 결과를 반환한다.
    return ReportSubmitResponse.from(savedReport, "IN_REVIEW");
  }

  /** 제출 요청에 필요한 기본 데이터를 검증한다. */
  private void validateRequest(Long assignmentId, ReportSubmitRequest request) {

    if (assignmentId == null
        || assignmentId <= 0
        || request == null
        || request.memo() == null
        || request.memo().isBlank()
        || request.memo().length() > 10000
        || request.assignmentVersion() == null
        || request.assignmentVersion() < 0) {

      throw new BusinessException(CommonErrorCode.VALIDATION_FAILED);
    }
  }

  /** 잠금 조회로 반환된 내부 제출 정보를 검증한다. */
  private void validateSubmissionContext(SubmissionContext context, Long assignmentId) {

    if (context == null
        || context.tenantId() == null
        || context.tenantId() <= 0
        || context.userId() == null
        || context.userId() <= 0
        || context.version() < 0
        || context.state() == null) {
      throw new BusinessException(ReportErrorCode.FORBIDDEN);
    }

    if (!Objects.equals(context.assignmentId(), assignmentId)) {
      throw new BusinessException(ReportErrorCode.NOT_FOUND);
    }
  }

  /** 첨부파일의 소유권, 업무 배정 및 사용 가능 상태를 검사한다. */
  private void validateAttachment(
      ReportAttachment attachment,
      Long tenantId,
      Long assignmentId,
      Long userId,
      LocalDateTime now) {

    // 다른 회사의 첨부파일은 사용할 수 없다.
    if (!Objects.equals(attachment.getTenantId(), tenantId)) {
      throw new BusinessException(ReportErrorCode.NOT_FOUND);
    }

    // 다른 업무에 등록된 첨부파일은 사용할 수 없다.
    if (!Objects.equals(attachment.getAssignmentId(), assignmentId)) {

      throw new BusinessException(ReportErrorCode.ATTACHMENT_CONFLICT);
    }

    // 다른 사용자가 업로드한 첨부파일은 사용할 수 없다.
    if (!Objects.equals(attachment.getUploadedBy(), userId)) {

      throw new BusinessException(ReportErrorCode.FORBIDDEN);
    }

    // 이미 연결된 첨부파일은 다시 사용할 수 없다.
    if (!attachment.isStaged() || attachment.getReportId() != null) {
      throw new BusinessException(ReportErrorCode.ATTACHMENT_CONFLICT);
    }

    // 유효기간이 지난 첨부파일은 사용할 수 없다.
    if (attachment.getExpiresAt() == null || attachment.isExpired(now)) {
      throw new BusinessException(ReportErrorCode.ATTACHMENT_CONFLICT);
    }
  }
}
