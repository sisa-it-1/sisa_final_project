package com.sisa.domain.organization.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

class InvitationTest {
  private final LocalDateTime expiresAt = LocalDateTime.of(2026, 12, 14, 10, 0);
  private final Invitation invitation =
      Invitation.issue(
          1L, null, "admin@example.com", TenantRole.HQ_ADMIN, null, "a".repeat(64), 2L, expiresAt);

  @Test
  void acceptsInvitationJustBeforeExpiration() {
    LocalDateTime acceptedAt = expiresAt.minusSeconds(1);
    invitation.accept(3L, acceptedAt);

    assertThat(invitation.getStatus()).isEqualTo(InvitationStatus.ACCEPTED);
    assertThat(invitation.getAcceptedBy()).isEqualTo(3L);
    assertThat(invitation.getAcceptedAt()).isEqualTo(acceptedAt);
  }

  @Test
  void rejectsInvitationAtExpiration() {
    assertThatThrownBy(() -> invitation.accept(3L, expiresAt))
        .isInstanceOf(IllegalStateException.class);

    assertThat(invitation.getStatus()).isEqualTo(InvitationStatus.PENDING);
    assertThat(invitation.getAcceptedBy()).isNull();
    assertThat(invitation.getAcceptedAt()).isNull();
  }
}
