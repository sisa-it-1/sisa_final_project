package com.sisa.domain.report.integration;

import com.sisa.domain.report.error.ReportErrorCode;
import com.sisa.domain.report.service.AttachmentReadAccess;
import com.sisa.domain.report.service.ReportQueryAccess;
import com.sisa.domain.report.service.ReportQueryAccess.QueryContext;
import com.sisa.domain.task.service.AssignmentActor;
import com.sisa.global.error.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** 첨부파일 조회 권한을 업무 배정 및 보고서 조회 기능과 연동한다. */
@Component
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReportAttachmentReadAccessAdapter implements AttachmentReadAccess {

  private final ReportActorResolver actorResolver;
  private final ReportAssignmentAuthorization authorization;
  private final ReportQueryAccess reportQueryAccess;

  /** 현재 인증된 조회 사용자의 정보를 반환한다. */
  @Override
  public ReadContext requireReader() {

    AssignmentActor actor = actorResolver.requireActor();

    return new ReadContext(actor.tenantId(), actor.userId());
  }

  /** 임시 첨부파일이 속한 업무 배정의 접근 권한을 확인한다. */
  @Override
  public void requireStagedReadAllowed(ReadContext context, Long assignmentId) {

    AssignmentActor actor = requireMatchingActor(context);

    authorization.requireAccessible(actor, assignmentId);
  }

  /** 보고서에 첨부된 파일은 보고서와 동일한 조회 권한을 적용한다. */
  @Override
  public void requireReportReadAllowed(ReadContext context, Long assignmentId, Long reportId) {

    AssignmentActor actor = requireMatchingActor(context);

    reportQueryAccess.requireReportReadAllowed(
        new QueryContext(actor.tenantId(), actor.userId()), assignmentId, reportId);
  }

  /** 전달받은 조회 정보와 현재 인증 정보가 일치하는지 확인한다. */
  private AssignmentActor requireMatchingActor(ReadContext context) {

    AssignmentActor actor = actorResolver.requireActor();

    if (!actor.tenantId().equals(context.tenantId()) || !actor.userId().equals(context.userId())) {

      throw new BusinessException(ReportErrorCode.FORBIDDEN);
    }

    return actor;
  }
}
