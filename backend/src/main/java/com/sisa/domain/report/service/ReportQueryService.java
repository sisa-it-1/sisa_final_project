package com.sisa.domain.report.service;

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
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.annotation.Transactional;

/** 업무 보고서의 이력, 상세 및 승인 대기 목록 조회를 담당하는 Service. */
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReportQueryService {

  // 기본 페이지 번호 (0부터 시작)
  private static final int DEFAULT_PAGE = 0;

  // 기본 페이지 크기
  private static final int DEFAULT_SIZE = 20;

  // 과도한 데이터 조회를 방지하기 위한 최대 페이지 크기
  private static final int MAX_SIZE = 100;

  private final ReportRepository reportRepository;
  private final ReportAttachmentRepository attachmentRepository;
  private final ReportQueryAccess queryAccess;

  /** 특정 업무 배정의 보고 이력을 조회한다. (RPT-API-05) */
  public ReportPageResponse<ReportSummary> getHistory(
      Long assignmentId, Integer page, Integer size) {

    // 업무 배정 ID와 페이지 요청값을 검사한다.
    validateId(assignmentId);

    PageRequest pageable = createPageRequest(page, size);

    // 현재 인증된 사용자 정보를 가져온다.
    QueryContext context = queryAccess.requireReader();

    validateContext(context);

    // 해당 업무 배정의 보고 이력을 조회할 권한이 있는지 확인한다.
    HistoryReadScope scope = queryAccess.requireHistoryReadAllowed(context, assignmentId);
    if (scope == null) {
      throw new BusinessException(ReportErrorCode.FORBIDDEN);
    }

    // 동일 회사와 업무 배정에 속한 보고서를 최신 회차순으로 조회한다.
    Page<Report> reports =
        switch (scope) {
          case ALL ->
              reportRepository.findAllByTenantIdAndAssignmentIdOrderByRevisionNoDesc(
                  context.tenantId(), assignmentId, pageable);
          case OWN_ONLY ->
              reportRepository.findAllByTenantIdAndAssignmentIdAndSubmittedByOrderByRevisionNoDesc(
                  context.tenantId(), assignmentId, context.userId(), pageable);
        };

    // 보고서 엔티티를 요약 응답 DTO로 변환한다.
    return ReportPageResponse.from(reports.map(ReportSummary::from));
  }

  /** 특정 업무 보고서의 상세 정보를 조회한다. (RPT-API-06) */
  public ReportDetailResponse getDetail(Long reportId) {

    // 잘못된 보고서 ID는 조회할 수 없다.
    validateId(reportId);

    // 현재 인증된 사용자 정보를 가져온다.
    QueryContext context = queryAccess.requireReader();

    validateContext(context);

    // 반드시 현재 회사에 소속된 보고서만 조회한다.
    Report report =
        reportRepository
            .findByTenantIdAndId(context.tenantId(), reportId)
            .orElseThrow(() -> new BusinessException(ReportErrorCode.NOT_FOUND));

    // 보고서가 소속된 업무 배정의 조회 권한을 검사한다.
    queryAccess.requireReportReadAllowed(context, report.getAssignmentId(), reportId);

    // 권한 검사가 완료된 후 연결된 첨부파일 정보를 조회한다.
    List<ReportAttachment> attachments =
        attachmentRepository.findAllByTenantIdAndAssignmentIdAndReportIdOrderByIdAsc(
            context.tenantId(), report.getAssignmentId(), reportId);

    // 보고서 본문 및 첨부파일 정보를 상세 응답 DTO로 변환한다.
    return ReportDetailResponse.from(report, attachments);
  }

  /** 현재 사용자의 승인 대기 보고서 목록을 조회한다. (RPT-API-07) */
  public ReportPageResponse<ReportSummary> getReviewQueue(
      Long branchId, Integer page, Integer size) {

    // 지점 ID는 선택 사항이지만 입력된 경우 유효해야 한다.
    if (branchId != null) {
      validateId(branchId);
    }

    // 페이지 요청값을 검사한다.
    PageRequest pageable = createPageRequest(page, size);

    // 현재 인증된 사용자 정보를 가져온다.
    QueryContext context = queryAccess.requireReader();

    validateContext(context);

    // 현재 사용자가 검토할 권한이 있는 업무 배정 ID를 조회한다.
    List<Long> assignmentIds = queryAccess.findReviewableAssignmentIds(context, branchId);

    // 권한 조회 결과가 비정상적인 경우 접근을 거부한다.
    if (assignmentIds == null) {
      throw new BusinessException(ReportErrorCode.FORBIDDEN);
    }

    // 검토 가능한 업무가 없으면 DB를 조회하지 않고 빈 페이지를 반환한다.
    if (assignmentIds.isEmpty()) {
      return ReportPageResponse.from(Page.<ReportSummary>empty(pageable));
    }

    // 검토 가능한 업무 중 최신 SUBMITTED 보고서만 조회한다.
    // 본인이 작성한 보고서는 검토 대상에서 제외한다.
    Page<Report> reports =
        reportRepository.findReviewQueue(
            context.tenantId(), assignmentIds, ReportStatus.SUBMITTED, context.userId(), pageable);

    // 조회 결과를 페이지 응답 DTO로 변환한다.
    return ReportPageResponse.from(reports.map(ReportSummary::from));
  }

  /** 조회 요청에 사용되는 ID의 유효성을 검사한다. */
  private void validateId(Long id) {

    if (id == null || id <= 0) {
      throw new BusinessException(CommonErrorCode.VALIDATION_FAILED);
    }
  }

  /** 인증된 사용자 및 회사 정보의 기본 유효성을 검사한다. */
  private void validateContext(QueryContext context) {

    if (context == null
        || context.tenantId() == null
        || context.tenantId() <= 0
        || context.userId() == null
        || context.userId() <= 0) {

      throw new BusinessException(ReportErrorCode.FORBIDDEN);
    }
  }

  /** 페이지 요청값을 검증하고 PageRequest 객체를 생성한다. */
  private PageRequest createPageRequest(Integer page, Integer size) {

    // 페이지 번호가 생략된 경우 기본값을 사용한다.
    int pageNumber = page == null ? DEFAULT_PAGE : page;

    // 페이지 크기가 생략된 경우 기본값을 사용한다.
    int pageSize = size == null ? DEFAULT_SIZE : size;

    // 음수 페이지 번호 및 허용 범위를 벗어난 크기를 거부한다.
    if (pageNumber < 0 || pageSize < 1 || pageSize > MAX_SIZE) {

      throw new BusinessException(CommonErrorCode.VALIDATION_FAILED);
    }

    return PageRequest.of(pageNumber, pageSize);
  }
}
