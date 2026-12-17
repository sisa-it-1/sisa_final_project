package com.sisa.domain.organization.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

class TenantMembershipTest {
  private static final LocalDateTime JOINED_AT = LocalDateTime.of(2026, 12, 14, 10, 0);

  @Test
  void rejectsEndTimeBeforeJoining() {
    TenantMembership membership = createMembership();

    assertThatThrownBy(() -> membership.deactivate(JOINED_AT.minusSeconds(1)))
        .isInstanceOf(IllegalArgumentException.class);

    assertThat(membership.getStatus()).isEqualTo(MembershipStatus.ACTIVE);
    assertThat(membership.getEndedAt()).isNull();
  }

  @Test
  void allowsEndTimeEqualToJoining() {
    TenantMembership membership = createMembership();

    membership.deactivate(JOINED_AT);

    assertThat(membership.getStatus()).isEqualTo(MembershipStatus.INACTIVE);
    assertThat(membership.getEndedAt()).isEqualTo(JOINED_AT);
  }

  private TenantMembership createMembership() {
    return TenantMembership.join(1L, 2L, TenantRole.MEMBER, JOINED_AT);
  }
}
