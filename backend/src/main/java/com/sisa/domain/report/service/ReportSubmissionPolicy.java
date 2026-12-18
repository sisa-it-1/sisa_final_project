package com.sisa.domain.report.service;

import com.sisa.domain.report.entity.Report;
import com.sisa.domain.report.entity.ReportStatus;
import com.sisa.domain.report.error.ReportErrorCode;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.CommonErrorCode;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/** 업무 보고서 제출 및 재제출에 필요한 공통 검증 로직. */
final class ReportSubmissionPolicy {

  private ReportSubmissionPolicy() {}

  /** 첨부파일 ID를 검증하고 오름차순으로 정렬한다. */
  static List<Long> validateAttachmentIds(List<String> attachmentIds) {

    // 첨부파일은 최소 1개, 최대 3개까지 허용한다.
    if (attachmentIds == null || attachmentIds.isEmpty() || attachmentIds.size() > 3) {
      throw new BusinessException(CommonErrorCode.VALIDATION_FAILED);
    }

    // 중복 ID 검사 및 잠금 순서 정렬을 위한 Set.
    Set<Long> sortedIds = new TreeSet<>();

    for (String value : attachmentIds) {

      // 첨부파일 ID는 양의 정수 문자열이어야 한다.
      if (value == null || !value.matches("[1-9][0-9]{0,18}")) {
        throw new BusinessException(CommonErrorCode.VALIDATION_FAILED);
      }

      Long attachmentId;

      try {
        // 문자열 ID를 DB에서 사용하는 Long 타입으로 변환한다.
        attachmentId = Long.valueOf(value);
      } catch (NumberFormatException e) {
        // Long 범위를 초과하는 ID는 거부한다.
        throw new BusinessException(CommonErrorCode.VALIDATION_FAILED);
      }

      // 동일한 첨부파일 ID가 중복 전달되면 제출을 거부한다.
      if (!sortedIds.add(attachmentId)) {
        throw new BusinessException(CommonErrorCode.VALIDATION_FAILED);
      }
    }

    // 첨부파일을 ID 오름차순으로 조회하고 잠그기 위해 반환한다.
    return List.copyOf(sortedIds);
  }

  /** 최초 제출 또는 재제출에 필요한 다음 제출 회차를 계산한다. */
  static int calculateRevision(Optional<Report> latestReport, boolean resubmission) {

    // 최초 제출은 기존 보고서가 없어야 한다.
    if (!resubmission) {

      if (latestReport.isPresent()) {
        throw new BusinessException(ReportErrorCode.STATE_CONFLICT);
      }

      return 1;
    }

    // 재제출은 기존 보고서가 반드시 존재해야 한다.
    Report report =
        latestReport.orElseThrow(() -> new BusinessException(ReportErrorCode.STATE_CONFLICT));

    // 가장 최근 보고서가 반려 상태인 경우에만 재제출할 수 있다.
    if (report.getStatus() != ReportStatus.REJECTED) {
      throw new BusinessException(ReportErrorCode.STATE_CONFLICT);
    }

    // 제출 회차의 정수 범위 초과를 방지한다.
    if (report.getRevisionNo() == Integer.MAX_VALUE) {
      throw new BusinessException(ReportErrorCode.STATE_CONFLICT);
    }

    // 반려된 기존 보고서는 유지하고 새로운 제출 회차를 생성한다.
    return report.getRevisionNo() + 1;
  }
}
