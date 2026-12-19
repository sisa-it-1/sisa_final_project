package com.sisa.domain.report.integration;

import com.sisa.domain.report.service.AttachmentCleanupAccess;
import com.sisa.domain.task.api.AssignmentAttachmentCleanupAccess;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 만료 첨부파일의 시스템 내부 정리 작업을 Task 잠금 계약과 연결한다. */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class ReportAttachmentCleanupAccessAdapter implements AttachmentCleanupAccess {

  private final AssignmentAttachmentCleanupAccess cleanupAccess;

  @Override
  public void lockForCleanup(Long tenantId, Long assignmentId) {

    cleanupAccess.lockForAttachmentCleanup(tenantId, assignmentId);
  }
}
