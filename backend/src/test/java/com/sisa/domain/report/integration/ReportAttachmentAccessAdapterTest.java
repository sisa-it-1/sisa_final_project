package com.sisa.domain.report.integration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.sisa.domain.report.service.AttachmentDeleteAccess.DeleteContext;
import com.sisa.domain.report.service.AttachmentReadAccess.ReadContext;
import com.sisa.domain.report.service.AttachmentUploadAccess.UploadContext;
import com.sisa.domain.report.service.ReportQueryAccess;
import com.sisa.domain.report.service.ReportQueryAccess.QueryContext;
import com.sisa.domain.task.api.AssignmentMutationAccess;
import com.sisa.domain.task.api.AssignmentView;
import com.sisa.domain.task.service.AssignmentActor;
import com.sisa.global.error.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ReportAttachmentAccessAdapterTest {

  @Mock private ReportActorResolver actorResolver;
  @Mock private ReportAssignmentAuthorization authorization;
  @Mock private AssignmentMutationAccess mutationAccess;
  @Mock private ReportQueryAccess queryAccess;
  @Mock private AssignmentActor actor;
  @Mock private AssignmentView view;

  private ReportAttachmentMutationAccessAdapter mutationAdapter;
  private ReportAttachmentReadAccessAdapter readAdapter;

  @BeforeEach
  void setUp() {

    mutationAdapter =
        new ReportAttachmentMutationAccessAdapter(actorResolver, authorization, mutationAccess);

    readAdapter = new ReportAttachmentReadAccessAdapter(actorResolver, authorization, queryAccess);

    when(actorResolver.requireActor()).thenReturn(actor);
    when(actor.tenantId()).thenReturn(1L);
    when(actor.userId()).thenReturn(10L);
  }

  /** 업로드 전 제출 권한을 검사한다. */
  @Test
  void allowsUpload() {

    assertEquals(new UploadContext(1L, 10L, 100L), mutationAdapter.requireUploadAllowed(100L));

    verify(authorization).requireSubmitAllowed(actor, 100L);
  }

  /** 잠금 획득 후 업로드 권한을 다시 검사한다. */
  @Test
  void locksForUpload() {

    when(mutationAccess.requireForMutation(actor, 100L)).thenReturn(view);

    assertEquals(new UploadContext(1L, 10L, 100L), mutationAdapter.lockForUpload(100L));

    var order = inOrder(mutationAccess, authorization);

    order.verify(mutationAccess).requireForMutation(actor, 100L);

    order.verify(authorization).requireSubmitAllowed(actor, view);
  }

  /** 삭제 요청자의 인증 정보를 반환한다. */
  @Test
  void resolvesDeleter() {

    assertEquals(new DeleteContext(1L, 10L), mutationAdapter.requireDeleter());
  }

  /** 삭제 시 업무 배정 잠금을 획득한다. */
  @Test
  void locksForDelete() {

    mutationAdapter.lockForDelete(new DeleteContext(1L, 10L), 100L);

    verify(mutationAccess).requireForMutation(actor, 100L);
  }

  /** 다른 사용자의 삭제 컨텍스트는 거부한다. */
  @Test
  void rejectsInvalidDeleteContext() {

    assertThrows(
        BusinessException.class,
        () -> mutationAdapter.lockForDelete(new DeleteContext(1L, 99L), 100L));

    verifyNoInteractions(mutationAccess);
  }

  /** 조회 요청자의 인증 정보를 반환한다. */
  @Test
  void resolvesReader() {

    assertEquals(new ReadContext(1L, 10L), readAdapter.requireReader());
  }

  /** 임시 첨부파일의 업무 접근 권한을 검사한다. */
  @Test
  void allowsStagedRead() {

    readAdapter.requireStagedReadAllowed(new ReadContext(1L, 10L), 100L);

    verify(authorization).requireAccessible(actor, 100L);
  }

  /** 제출된 첨부파일은 보고서 조회 권한을 적용한다. */
  @Test
  void allowsReportRead() {

    readAdapter.requireReportReadAllowed(new ReadContext(1L, 10L), 100L, 200L);

    verify(queryAccess).requireReportReadAllowed(new QueryContext(1L, 10L), 100L, 200L);
  }

  /** 다른 사용자의 조회 컨텍스트는 거부한다. */
  @Test
  void rejectsInvalidReadContext() {

    assertThrows(
        BusinessException.class,
        () -> readAdapter.requireStagedReadAllowed(new ReadContext(1L, 99L), 100L));

    verifyNoInteractions(authorization, queryAccess);
  }
}
