package com.sisa.domain.task.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.sisa.domain.organization.entity.OrganizationStatus;
import com.sisa.domain.organization.entity.Tenant;
import com.sisa.domain.organization.entity.TenantMembership;
import com.sisa.domain.organization.entity.TenantRole;
import com.sisa.domain.organization.error.OrganizationErrorCode;
import com.sisa.domain.organization.repository.BranchMembershipRepository;
import com.sisa.domain.organization.repository.BranchRepository;
import com.sisa.domain.organization.repository.TenantMembershipRepository;
import com.sisa.domain.organization.repository.TenantRepository;
import com.sisa.domain.organization.service.MembershipAccessService;
import com.sisa.domain.task.error.TaskErrorCode;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.global.error.BusinessException;
import com.sisa.global.error.ErrorCode;
import com.sisa.global.security.AuthenticatedUser;
import com.sisa.global.security.TenantContext;
import java.time.LocalDateTime;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class TaskActorResolverTest {

  @Mock private TenantMembershipRepository tenantMembershipRepository;
  @Mock private TenantRepository tenantRepository;
  @Mock private UserRepository userRepository;

  private TaskActorResolver resolver;

  private final AuthenticatedUser principal =
      new AuthenticatedUser(
          1L, "user@example.com", "test-user", UserStatus.ACTIVE, TenantContext.tenant(10L));

  @BeforeEach
  void setUp() {
    var membershipAccess =
        new MembershipAccessService(
            userRepository,
            tenantRepository,
            tenantMembershipRepository,
            mock(BranchRepository.class),
            mock(BranchMembershipRepository.class));
    resolver = new TaskActorResolver(tenantMembershipRepository, membershipAccess);
  }

  @Test
  void resolvesHqAdmin() {
    activeUser();
    membership(TenantRole.HQ_ADMIN, 10L);
    given(tenantRepository.findByIdAndStatus(10L, OrganizationStatus.ACTIVE))
        .willReturn(Optional.of(Tenant.create("Selected tenant")));

    assertThat(resolver.resolve(principal, 10L))
        .isEqualTo(new TaskActor(1L, 10L, TaskRole.HQ_ADMIN));
  }

  @Test
  void rejectsMember() {
    activeUser();
    membership(TenantRole.MEMBER, 10L);
    given(tenantRepository.findByIdAndStatus(10L, OrganizationStatus.ACTIVE))
        .willReturn(Optional.of(Tenant.create("Selected tenant")));

    assertDenied(10L, TaskErrorCode.TASK_ACCESS_DENIED);
  }

  @Test
  void rejectsUserWithoutMembership() {
    activeUser();

    assertDenied(10L, OrganizationErrorCode.MEMBERSHIP_REQUIRED);
    verifyNoInteractions(tenantRepository);
  }

  @Test
  void rejectsInactiveMembership() {
    activeUser();
    TenantMembership membership = membership(TenantRole.HQ_ADMIN, 10L);
    membership.deactivate(LocalDateTime.now().plusMinutes(1));

    assertDenied(10L, OrganizationErrorCode.MEMBERSHIP_REQUIRED);
    verifyNoInteractions(tenantRepository);
  }

  @Test
  void rejectsInactiveTenant() {
    activeUser();
    membership(TenantRole.HQ_ADMIN, 10L);

    assertDenied(10L, OrganizationErrorCode.NOT_FOUND);
  }

  private void assertDenied(Long pathTenantId, ErrorCode errorCode) {
    assertThatThrownBy(() -> resolver.resolve(principal, pathTenantId))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(errorCode));
  }

  private void activeUser() {
    User user = mock(User.class);
    given(user.isActive()).willReturn(true);
    given(userRepository.findById(1L)).willReturn(Optional.of(user));
  }

  private TenantMembership membership(TenantRole role, long tenantId) {
    TenantMembership membership = TenantMembership.join(tenantId, 1L, role, LocalDateTime.now());
    given(tenantMembershipRepository.findByTenantIdAndUserId(tenantId, 1L))
        .willReturn(Optional.of(membership));
    return membership;
  }
}
