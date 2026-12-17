package com.sisa.domain.organization.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.sisa.domain.organization.dto.TenantMembershipResponse;
import com.sisa.domain.organization.entity.OrganizationStatus;
import com.sisa.domain.organization.entity.Tenant;
import com.sisa.domain.organization.entity.TenantMembership;
import com.sisa.domain.organization.entity.TenantRole;
import com.sisa.domain.organization.repository.TenantMembershipRepository;
import com.sisa.domain.organization.repository.TenantRepository;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.security.AuthenticatedUser;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class TenantMembershipServiceTest {

  @Mock private TenantMembershipRepository tenantMembershipRepository;

  @Mock private TenantRepository tenantRepository;

  @InjectMocks private TenantMembershipService tenantMembershipService;

  private AuthenticatedUser principal;

  @BeforeEach
  void setUp() {
    principal = new AuthenticatedUser(1L, "user@example.com", "test-user", UserStatus.ACTIVE);
  }

  @Test
  @DisplayName("활성 회사 소속 목록을 조회한다")
  void returnsActiveMemberships() {
    TenantMembership membership = mock(TenantMembership.class);
    Tenant tenant = mock(Tenant.class);

    when(membership.getTenantId()).thenReturn(10L);
    when(membership.getRole()).thenReturn(TenantRole.HQ_ADMIN);

    when(tenantMembershipRepository.findAllByUser_IdAndStatus(1L, OrganizationStatus.ACTIVE))
        .thenReturn(List.of(membership));

    when(tenantRepository.findByIdAndStatus(10L, OrganizationStatus.ACTIVE))
        .thenReturn(Optional.of(tenant));

    when(tenant.getId()).thenReturn(10L);
    when(tenant.getName()).thenReturn("테스트 회사");

    List<TenantMembershipResponse> result = tenantMembershipService.getMyMemberships(principal);

    assertThat(result).hasSize(1);
    assertThat(result.get(0).tenantId()).isEqualTo(10L);
    assertThat(result.get(0).tenantName()).isEqualTo("테스트 회사");
    assertThat(result.get(0).role()).isEqualTo(TenantRole.HQ_ADMIN);
  }

  @Test
  @DisplayName("활성 회사가 아닌 소속은 조회 결과에서 제외한다")
  void excludesInactiveTenant() {
    TenantMembership membership = mock(TenantMembership.class);

    when(membership.getTenantId()).thenReturn(10L);

    when(tenantMembershipRepository.findAllByUser_IdAndStatus(1L, OrganizationStatus.ACTIVE))
        .thenReturn(List.of(membership));

    when(tenantRepository.findByIdAndStatus(10L, OrganizationStatus.ACTIVE))
        .thenReturn(Optional.empty());

    List<TenantMembershipResponse> result = tenantMembershipService.getMyMemberships(principal);

    assertThat(result).isEmpty();
  }

  @Test
  @DisplayName("활성 회사 소속이 없으면 빈 목록을 반환한다")
  void returnsEmptyListWhenNoMemberships() {
    when(tenantMembershipRepository.findAllByUser_IdAndStatus(1L, OrganizationStatus.ACTIVE))
        .thenReturn(List.of());

    List<TenantMembershipResponse> result = tenantMembershipService.getMyMemberships(principal);

    assertThat(result).isEmpty();

    verifyNoInteractions(tenantRepository);
  }
}
