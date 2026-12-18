package com.sisa.domain.report.integration;

import com.sisa.domain.report.error.ReportErrorCode;
import com.sisa.domain.report.service.AttachmentDeleteAccess;
import com.sisa.domain.report.service.AttachmentUploadAccess;
import com.sisa.domain.task.api.AssignmentMutationAccess;
import com.sisa.domain.task.api.AssignmentView;
import com.sisa.domain.task.service.AssignmentActor;
import com.sisa.global.error.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 첨부파일 업로드 및 삭제 권한을 업무 배정 기능과 연동한다. */
@Component
@RequiredArgsConstructor
public class ReportAttachmentMutationAccessAdapter
    implements AttachmentUploadAccess, AttachmentDeleteAccess {

  private final ReportActorResolver actorResolver;
  private final ReportAssignmentAuthorization authorization;
  private final AssignmentMutationAccess mutationAccess;

  /** 실제 파일을 저장하기 전에 업로드 권한을 확인한다. */
  @Override
  @Transactional(readOnly = true)
  public UploadContext requireUploadAllowed(Long assignmentId) {

    AssignmentActor actor = actorResolver.requireActor();

    authorization.requireSubmitAllowed(actor, assignmentId);

    return new UploadContext(actor.tenantId(), actor.userId(), assignmentId);
  }

  /** 업무 배정을 잠근 후 업로드 권한과 상태를 다시 확인한다. */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public UploadContext lockForUpload(Long assignmentId) {

    AssignmentActor actor = actorResolver.requireActor();

    AssignmentView view = mutationAccess.requireForMutation(actor, assignmentId);

    authorization.requireSubmitAllowed(actor, view);

    return new UploadContext(actor.tenantId(), actor.userId(), assignmentId);
  }

  /** 현재 인증된 삭제 요청자의 정보를 반환한다. */
  @Override
  public DeleteContext requireDeleter() {

    AssignmentActor actor = actorResolver.requireActor();

    return new DeleteContext(actor.tenantId(), actor.userId());
  }

  /** 업무 배정을 잠그고 삭제 요청자의 접근 권한을 확인한다. */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public void lockForDelete(DeleteContext context, Long assignmentId) {

    AssignmentActor actor = actorResolver.requireActor();

    if (!actor.tenantId().equals(context.tenantId()) || !actor.userId().equals(context.userId())) {

      throw new BusinessException(ReportErrorCode.FORBIDDEN);
    }

    mutationAccess.requireForMutation(actor, assignmentId);
  }
}
