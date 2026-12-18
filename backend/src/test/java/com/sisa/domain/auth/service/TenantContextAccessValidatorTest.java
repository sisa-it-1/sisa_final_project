package com.sisa.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.sisa.domain.auth.error.AuthErrorCode;
import com.sisa.domain.organization.access.MembershipAccess;
import com.sisa.domain.organization.error.OrganizationErrorCode;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.CommonErrorCode;
import com.sisa.global.security.AuthScope;
import com.sisa.global.security.AuthenticatedSession;
import com.sisa.global.security.AuthenticatedUser;
import com.sisa.global.security.TenantContext;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
@DisplayName("会社コンテキスト変更前の所属検証テスト")
class TenantContextAccessValidatorTest {

  private static final Long USER_ID = 42L;
  private static final UUID SESSION_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");
  private static final TenantContext ACCOUNT = TenantContext.account();
  private static final TenantContext FIRST = TenantContext.tenant(101L);
  private static final TenantContext SECOND = TenantContext.tenant(Long.MAX_VALUE);
  private static final AuthenticatedUser USER =
      new AuthenticatedUser(USER_ID, "user@example.com", "Sample User", UserStatus.ACTIVE);

  @Mock private AuthenticatedUserService authenticatedUserService;
  @Mock private MembershipAccess membershipAccess;

  private TenantContextAccessValidator validator;

  @BeforeEach
  void setUp() {
    validator = new TenantContextAccessValidator(authenticatedUserService, membershipAccess);
  }

  @ParameterizedTest
  @MethodSource("transitions")
  @DisplayName("有効会員を確認し選択先の会社所属のみ検証する")
  void authorizesContextTransition(TenantContext current, TenantContext target) {
    when(authenticatedUserService.load(USER_ID)).thenReturn(USER);

    assertThat(validator.authorize(session(current), target)).isSameAs(USER);

    if (target.scope() == AuthScope.TENANT) {
      InOrder order = inOrder(authenticatedUserService, membershipAccess);
      order.verify(authenticatedUserService).load(USER_ID);
      order.verify(membershipAccess).requireTenant(USER_ID, target.tenantId());
      order.verifyNoMoreInteractions();
    } else {
      verify(authenticatedUserService).load(USER_ID);
      verifyNoInteractions(membershipAccess);
    }
    verifyNoMoreInteractions(authenticatedUserService, membershipAccess);
    assertThat(USER.tenantContext()).isEqualTo(ACCOUNT);
  }

  static Stream<Arguments> transitions() {
    return Stream.of(
        Arguments.of(ACCOUNT, FIRST),
        Arguments.of(FIRST, SECOND),
        Arguments.of(FIRST, FIRST),
        Arguments.of(FIRST, ACCOUNT),
        Arguments.of(ACCOUNT, ACCOUNT));
  }

  @Test
  @DisplayName("認証セッションがない場合はDBを参照しない")
  void rejectsMissingSession() {
    assertThatThrownBy(() -> validator.authorize(null, FIRST))
        .isInstanceOf(NullPointerException.class);
    verifyNoInteractions(authenticatedUserService, membershipAccess);
  }

  @Test
  @DisplayName("変更先がない場合はDBを参照しない")
  void rejectsMissingTarget() {
    assertThatThrownBy(() -> validator.authorize(session(ACCOUNT), null))
        .isInstanceOf(NullPointerException.class);
    verifyNoInteractions(authenticatedUserService, membershipAccess);
  }

  @Test
  @DisplayName("会員取得結果がnullの場合は所属を検証しない")
  void rejectsMissingUser() {
    when(authenticatedUserService.load(USER_ID)).thenReturn(null);
    assertThatThrownBy(() -> validator.authorize(session(ACCOUNT), FIRST))
        .isInstanceOf(IllegalStateException.class);
    verify(authenticatedUserService).load(USER_ID);
    verifyNoInteractions(membershipAccess);
  }

  @Test
  @DisplayName("認証セッションと会員IDが不一致の場合は拒否する")
  void rejectsMismatchedUser() {
    when(authenticatedUserService.load(USER_ID))
        .thenReturn(new AuthenticatedUser(43L, "other@example.com", "Other", UserStatus.ACTIVE));
    assertThatThrownBy(() -> validator.authorize(session(ACCOUNT), FIRST))
        .isInstanceOf(IllegalStateException.class);
    verify(authenticatedUserService).load(USER_ID);
    verifyNoInteractions(membershipAccess);
  }

  @Test
  @DisplayName("ACCOUNTへの復帰でも無効な会員を拒否する")
  void rejectsInactiveUserEvenWhenClearingContext() {
    BusinessException failure = new BusinessException(AuthErrorCode.ACCESS_TOKEN_INVALID);
    when(authenticatedUserService.load(USER_ID)).thenThrow(failure);
    assertThatThrownBy(() -> validator.authorize(session(FIRST), ACCOUNT)).isSameAs(failure);
    verify(authenticatedUserService).load(USER_ID);
    verifyNoInteractions(membershipAccess);
  }

  @ParameterizedTest
  @EnumSource(OrganizationErrorCode.class)
  @DisplayName("会社所属検証の業務エラーを維持する")
  void preservesMembershipError(OrganizationErrorCode code) {
    BusinessException failure = new BusinessException(code);
    when(authenticatedUserService.load(USER_ID)).thenReturn(USER);
    doThrow(failure).when(membershipAccess).requireTenant(USER_ID, SECOND.tenantId());
    assertThatThrownBy(() -> validator.authorize(session(FIRST), SECOND)).isSameAs(failure);
    InOrder order = inOrder(authenticatedUserService, membershipAccess);
    order.verify(authenticatedUserService).load(USER_ID);
    order.verify(membershipAccess).requireTenant(USER_ID, SECOND.tenantId());
    verifyNoMoreInteractions(authenticatedUserService, membershipAccess);
  }

  @Test
  @DisplayName("会員取得障害を認証成功として扱わない")
  void propagatesUserLookupFailure() {
    BusinessException failure = new BusinessException(CommonErrorCode.INTERNAL_SERVER_ERROR);
    when(authenticatedUserService.load(USER_ID)).thenThrow(failure);
    assertThatThrownBy(() -> validator.authorize(session(ACCOUNT), FIRST)).isSameAs(failure);
    verify(authenticatedUserService).load(USER_ID);
    verifyNoInteractions(membershipAccess);
  }

  @Test
  @DisplayName("所属確認基盤の障害を認証成功として扱わない")
  void propagatesMembershipInfrastructureFailure() {
    IllegalStateException failure = new IllegalStateException("Membership lookup failed.");
    when(authenticatedUserService.load(USER_ID)).thenReturn(USER);
    doThrow(failure).when(membershipAccess).requireTenant(USER_ID, FIRST.tenantId());
    assertThatThrownBy(() -> validator.authorize(session(ACCOUNT), FIRST)).isSameAs(failure);
    verify(authenticatedUserService).load(USER_ID);
    verify(membershipAccess).requireTenant(USER_ID, FIRST.tenantId());
    verifyNoMoreInteractions(authenticatedUserService, membershipAccess);
  }

  private static AuthenticatedSession session(TenantContext current) {
    return new AuthenticatedSession(USER_ID, SESSION_ID, current);
  }
}
