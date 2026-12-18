package com.sisa.domain.organization.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.organization.entity.Tenant;
import com.sisa.domain.organization.event.BranchCreatedEvent;
import com.sisa.domain.organization.event.TenantCreatedEvent;
import com.sisa.domain.organization.repository.BranchRepository;
import com.sisa.domain.organization.repository.TenantMembershipRepository;
import com.sisa.domain.organization.repository.TenantRepository;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.support.container.TestcontainersConfiguration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@SpringBootTest
@ActiveProfiles("test")
@Import({
  TestcontainersConfiguration.class,
  OrganizationCreationEventIntegrationTest.ListenerConfiguration.class
})
class OrganizationCreationEventIntegrationTest {
  @Autowired private TenantService tenantService;
  @Autowired private BranchService branchService;
  @Autowired private TenantRepository tenants;
  @Autowired private BranchRepository branches;
  @Autowired private TenantMembershipRepository memberships;
  @Autowired private UserRepository users;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private CreationListener listener;

  @Test
  void listenerFailureRollsBackTenantWithCreatorMembershipAndRollsBackBranch() {
    User creator =
        users.save(
            User.createVerified(
                UUID.randomUUID() + "@example.com", "社員", LocalDateTime.now(ZoneOffset.UTC)));
    try {
      listener.failTenantCreation = true;
      assertThatThrownBy(() -> tenantService.create(creator.getId(), "会社"))
          .isInstanceOf(IllegalStateException.class)
          .hasMessage("Tenant board creation failed");
      assertThat(listener.tenantEvent).isNotNull();
      assertThat(tenants.findById(listener.tenantEvent.tenantId())).isEmpty();
      assertThat(
              memberships.findByTenantIdAndUserId(listener.tenantEvent.tenantId(), creator.getId()))
          .isEmpty();

      listener.failTenantCreation = false;
      Tenant tenant = tenantService.create(creator.getId(), "会社");
      assertThat(listener.tenantEvent).isEqualTo(new TenantCreatedEvent(tenant.getId()));

      assertThatThrownBy(() -> branchService.create(creator.getId(), tenant.getId(), "店舗", null))
          .isInstanceOf(IllegalStateException.class)
          .hasMessage("Branch board creation failed");
      assertThat(listener.branchEvent).isNotNull();
      assertThat(listener.branchEvent.tenantId()).isEqualTo(tenant.getId());
      assertThat(branches.findById(listener.branchEvent.branchId())).isEmpty();
      assertThat(tenants.findById(tenant.getId())).isPresent();
    } finally {
      if (listener.tenantEvent != null) {
        Long tenantId = listener.tenantEvent.tenantId();
        jdbc.update("DELETE FROM boards WHERE tenant_id = ?", tenantId);
        jdbc.update("DELETE FROM branches WHERE tenant_id = ?", tenantId);
        jdbc.update("DELETE FROM tenant_memberships WHERE tenant_id = ?", tenantId);
        jdbc.update("DELETE FROM tenants WHERE id = ?", tenantId);
      }
      users.deleteById(creator.getId());
    }
  }

  @TestConfiguration
  static class ListenerConfiguration {
    @Bean
    CreationListener creationListener() {
      return new CreationListener();
    }
  }

  static class CreationListener {
    private boolean failTenantCreation;
    private TenantCreatedEvent tenantEvent;
    private BranchCreatedEvent branchEvent;

    @EventListener
    public void onTenantCreated(TenantCreatedEvent event) {
      assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
      tenantEvent = event;
      if (failTenantCreation) throw new IllegalStateException("Tenant board creation failed");
    }

    @EventListener
    public void onBranchCreated(BranchCreatedEvent event) {
      assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
      branchEvent = event;
      throw new IllegalStateException("Branch board creation failed");
    }
  }
}
