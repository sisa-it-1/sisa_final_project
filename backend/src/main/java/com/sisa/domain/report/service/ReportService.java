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

    validateRequest(assignmentId, request);

    List<Long> attachmentIds =
        ReportSubmissionPolicy.validateAttachmentIds(request.attachmentIds());

    SubmissionContext context = submissionAccess.lockForSubmission(assignmentId);

    if (context.version() != request.assignmentVersion()) {
      throw new BusinessException(ReportErrorCode.STATE_CONFLICT);
    }

    Long tenantId = context.tenantId();
    Long userId = context.userId();

    boolean resubmission = context.state() == SubmissionState.REJECTED;

    Optional<Report> latestReport =
        reportRepository.findFirstForUpdateByTenantIdAndAssignmentIdOrderByRevisionNoDesc(
            tenantId, assignmentId);

    int revisionNo = ReportSubmissionPolicy.calculateRevision(latestReport, resubmission);

    List<ReportAttachment> attachments = new ArrayList<>();

    for (Long attachmentId : attachmentIds) {
      ReportAttachment attachment =
          reportAttachmentRepository
              .findForUpdateByTenantIdAndId(tenantId, attachmentId)
              .orElseThrow(() -> new BusinessException(ReportErrorCode.NOT_FOUND));

      attachments.add(attachment);
    }

    LocalDateTime now =
        LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);

    for (ReportAttachment attachment : attachments) {
      validateAttachment(attachment, assignmentId, userId, now);
    }

    Report report = Report.create(tenantId, assignmentId, revisionNo, userId, request.memo(), now);

    Report savedReport = reportRepository.saveAndFlush(report);

    for (ReportAttachment attachment : attachments) {
      attachment.attachTo(savedReport, now);
    }

    submissionAccess.markInReview(context);

    reportRepository.flush();

    TaskAssignment assignment =
        taskAssignmentRepository
            .findByTenantIdAndId(tenantId, assignmentId)
            .orElseThrow(() -> new BusinessException(ReportErrorCode.NOT_FOUND));

    notificationCreationService.notifyReportSubmitted(
        tenantId, assignment.getBranchId(), assignmentId, savedReport.getId());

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

  /** 첨부파일의 소유권, 업무 배정 및 사용 가능 상태를 검사한다. */
  private void validateAttachment(
      ReportAttachment attachment, Long assignmentId, Long userId, LocalDateTime now) {

    if (!Objects.equals(attachment.getAssignmentId(), assignmentId)) {
      throw new BusinessException(ReportErrorCode.ATTACHMENT_CONFLICT);
    }

    if (!Objects.equals(attachment.getUploadedBy(), userId)) {
      throw new BusinessException(ReportErrorCode.FORBIDDEN);
    }

    if (!attachment.isStaged()) {
      throw new BusinessException(ReportErrorCode.ATTACHMENT_CONFLICT);
    }

    if (attachment.isExpired(now)) {
      throw new BusinessException(ReportErrorCode.ATTACHMENT_CONFLICT);
    }
  }
}
