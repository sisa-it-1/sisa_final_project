package com.sisa.domain.organization.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

class TenantMembershipTest {

  @Test
  void rejectsEndTimeBeforeJoining() {
    LocalDateTime joinedAt = LocalDateTime.of(2026, 12, 14, 10, 0);
    TenantMembership membership = TenantMembership.join(1L, 2L, TenantRole.MEMBER, joinedAt);

    assertThatThrownBy(() -> membership.deactivate(joinedAt.minusSeconds(1)))
        .isInstanceOf(IllegalArgumentException.class);

    assertThat(membership.getStatus()).isEqualTo(MembershipStatus.ACTIVE);
    assertThat(membership.getEndedAt()).isNull();
  }

  @Test
  void allowsEndTimeEqualToJoining() {
    LocalDateTime joinedAt = LocalDateTime.of(2026, 12, 14, 10, 0);
    TenantMembership membership = TenantMembership.join(1L, 2L, TenantRole.MEMBER, joinedAt);

    membership.deactivate(joinedAt);

    assertThat(membership.getStatus()).isEqualTo(MembershipStatus.INACTIVE);
    assertThat(membership.getEndedAt()).isEqualTo(joinedAt);
  }
}
