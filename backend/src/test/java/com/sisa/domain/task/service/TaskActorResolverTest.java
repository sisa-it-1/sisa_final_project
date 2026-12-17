package com.sisa.domain.task.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import com.sisa.domain.organization.entity.OrganizationStatus;
import com.sisa.domain.organization.entity.Tenant;
import com.sisa.domain.organization.entity.TenantMembership;
import com.sisa.domain.organization.entity.TenantRole;
import com.sisa.domain.organization.repository.TenantMembershipRepository;
import com.sisa.domain.organization.repository.TenantRepository;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.error.BusinessException;
import com.sisa.global.security.AuthenticatedUser;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class TaskActorResolverTest {

  @Mock private TenantMembershipRepository tenantMembershipRepository;

  @Mock private TenantRepository tenantRepository;

  private TaskActorResolver resolver;

  private final AuthenticatedUser principal =
      new AuthenticatedUser(1L, "user@example.com", "test-user", UserStatus.ACTIVE);

  @BeforeEach
  void setUp() {
    resolver = new TaskActorResolver(tenantMembershipRepository, tenantRepository);
  }

  @Test
  @DisplayName("활성 회사의 HQ_ADMIN은 업무 접근이 허용된다")
  void resolvesHqAdmin() {
    Tenant tenant = mock(Tenant.class);
    TenantMembership membership = mock(TenantMembership.class);

    given(tenantRepository.findByIdAndStatus(10L, OrganizationStatus.ACTIVE))
        .willReturn(Optional.of(tenant));
    given(
            tenantMembershipRepository.findAllByUser_IdAndTenantIdAndStatus(
                1L, 10L, OrganizationStatus.ACTIVE))
        .willReturn(List.of(membership));
    given(membership.getRole()).willReturn(TenantRole.HQ_ADMIN);

    TaskActor actor = resolver.resolve(principal, 10L);

    assertThat(actor.userId()).isEqualTo(1L);
    assertThat(actor.tenantId()).isEqualTo(10L);
    assertThat(actor.role()).isEqualTo(TaskRole.HQ_ADMIN);
  }

  @Test
  @DisplayName("일반 MEMBER는 업무 접근이 거부된다")
  void rejectsMember() {
    Tenant tenant = mock(Tenant.class);
    TenantMembership membership = mock(TenantMembership.class);

    given(tenantRepository.findByIdAndStatus(10L, OrganizationStatus.ACTIVE))
        .willReturn(Optional.of(tenant));
    given(
            tenantMembershipRepository.findAllByUser_IdAndTenantIdAndStatus(
                1L, 10L, OrganizationStatus.ACTIVE))
        .willReturn(List.of(membership));
    given(membership.getRole()).willReturn(TenantRole.MEMBER);

    assertThatThrownBy(() -> resolver.resolve(principal, 10L))
        .isInstanceOf(BusinessException.class);
  }

  @Test
  @DisplayName("회사에 소속되지 않은 사용자는 업무 접근이 거부된다")
  void rejectsUserWithoutMembership() {
    Tenant tenant = mock(Tenant.class);

    given(tenantRepository.findByIdAndStatus(10L, OrganizationStatus.ACTIVE))
        .willReturn(Optional.of(tenant));
    given(
            tenantMembershipRepository.findAllByUser_IdAndTenantIdAndStatus(
                1L, 10L, OrganizationStatus.ACTIVE))
        .willReturn(List.of());

    assertThatThrownBy(() -> resolver.resolve(principal, 10L))
        .isInstanceOf(BusinessException.class);
  }

  @Test
  @DisplayName("비활성 회사는 업무 접근이 거부된다")
  void rejectsInactiveTenant() {
    given(tenantRepository.findByIdAndStatus(10L, OrganizationStatus.ACTIVE))
        .willReturn(Optional.empty());

    assertThatThrownBy(() -> resolver.resolve(principal, 10L))
        .isInstanceOf(BusinessException.class);
  }
}
