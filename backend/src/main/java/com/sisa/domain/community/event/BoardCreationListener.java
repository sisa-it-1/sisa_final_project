package com.sisa.domain.community.event;

import com.sisa.domain.community.service.BoardService;
import com.sisa.domain.organization.event.BranchCreatedEvent;
import com.sisa.domain.organization.event.TenantCreatedEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 会社・店舗が作成されたときに、掲示板を自動で作成する。
 *
 * <p>作成と同じトランザクションで動く。掲示板の作成に失敗した場合は、会社・店舗の作成も取り消される。
 */
@Component
@RequiredArgsConstructor
public class BoardCreationListener {

  private final BoardService boardService;

  /** 会社の作成時に全社掲示板を作る */
  @EventListener
  public void onTenantCreated(TenantCreatedEvent event) {
    boardService.ensureTenantBoard(event.tenantId());
  }

  /** 店舗の作成時に店舗掲示板を作る */
  @EventListener
  public void onBranchCreated(BranchCreatedEvent event) {
    boardService.ensureBranchBoard(event.tenantId(), event.branchId());
  }
}
