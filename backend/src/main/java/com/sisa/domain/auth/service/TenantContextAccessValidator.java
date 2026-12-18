package com.sisa.domain.auth.service;

import com.sisa.domain.organization.access.MembershipAccess;
import com.sisa.global.security.AuthScope;
import com.sisa.global.security.AuthenticatedSession;
import com.sisa.global.security.AuthenticatedUser;
import com.sisa.global.security.TenantContext;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Validates the active user and target membership before a context change. */
@Component
@RequiredArgsConstructor
class TenantContextAccessValidator {

  private final AuthenticatedUserService authenticatedUserService;
  private final MembershipAccess membershipAccess;

  AuthenticatedUser authorize(AuthenticatedSession session, TenantContext target) {

    Objects.requireNonNull(session, "Authenticated session must not be null.");
    Objects.requireNonNull(target, "Target tenant context must not be null.");

    AuthenticatedUser user = authenticatedUserService.load(session.userId());
    if (user == null || !session.userId().equals(user.userId())) {
      throw new IllegalStateException("Authenticated user lookup returned an inconsistent result.");
    }

    // 選択先の会社のみ検証する。ACCOUNTへの復帰に旧会社の所属を要求しない。
    if (target.scope() == AuthScope.TENANT) {
      membershipAccess.requireTenant(session.userId(), target.tenantId());
    }

    return user;
  }
}
