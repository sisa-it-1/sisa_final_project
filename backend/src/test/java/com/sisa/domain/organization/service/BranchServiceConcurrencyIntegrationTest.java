package com.sisa.domain.organization.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.sisa.domain.organization.entity.Tenant;
import com.sisa.domain.organization.entity.TenantMembership;
import com.sisa.domain.organization.entity.TenantRole;
import com.sisa.domain.organization.error.OrganizationErrorCode;
import com.sisa.domain.organization.repository.BranchRepository;
import com.sisa.domain.organization.repository.TenantMembershipRepository;
import com.sisa.domain.organization.repository.TenantRepository;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.global.error.BusinessException;
import com.sisa.support.container.TestcontainersConfiguration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.aopalliance.intercept.MethodInterceptor;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.Advised;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.aop.support.NameMatchMethodPointcut;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class BranchServiceConcurrencyIntegrationTest {

  private static final LocalDateTime JOINED_AT = LocalDateTime.of(2026, 12, 13, 9, 0);

  @Autowired private BranchService branchService;
  @Autowired private BranchRepository branchRepository;
  @Autowired private TenantRepository tenantRepository;
  @Autowired private TenantMembershipRepository tenantMembershipRepository;
  @Autowired private UserRepository userRepository;
  @Autowired private JdbcTemplate jdbcTemplate;
  @Autowired private TransactionTemplate transactionTemplate;

  @Test
  void createsOnlyOneBranchForConcurrentRequestsWithSameName() throws Exception {
    String suffix = UUID.randomUUID().toString();
    String branchName = "新宿店-" + suffix;

    Fixture fixture = createFixture(suffix);
    Long tenantId = fixture.tenantId();
    Long userId = fixture.userId();

    CyclicBarrier barrier = new CyclicBarrier(2);

    NameMatchMethodPointcut pointcut = new NameMatchMethodPointcut();
    pointcut.setMappedName("existsByTenantIdAndName");

    MethodInterceptor interceptor =
        invocation -> {
          Object result = invocation.proceed();
          Object[] arguments = invocation.getArguments();

          if (tenantId.equals(arguments[0]) && branchName.equals(arguments[1])) {
            assertThat(result).isEqualTo(false);
            barrier.await(10, TimeUnit.SECONDS);
          }

          return result;
        };

    DefaultPointcutAdvisor advisor = new DefaultPointcutAdvisor(pointcut, interceptor);

    Advised advised = null;
    boolean advisorAdded = false;

    try {
      assertThat(branchRepository).isInstanceOf(Advised.class);

      advised = (Advised) branchRepository;
      advised.addAdvisor(0, advisor);
      advisorAdded = true;

      try (var executor = Executors.newFixedThreadPool(2)) {
        var first = executor.submit(() -> createBranch(userId, tenantId, branchName));
        var second = executor.submit(() -> createBranch(userId, tenantId, branchName));

        assertThat(List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS)))
            .containsExactlyInAnyOrder(true, false);
      }

      Long branchCount =
          jdbcTemplate.queryForObject(
              "SELECT COUNT(*) FROM branches WHERE tenant_id = ? AND name = ?",
              Long.class,
              tenantId,
              branchName);

      assertThat(branchCount).isEqualTo(1L);

    } finally {
      if (advisorAdded) {
        advised.removeAdvisor(advisor);
      }

      deleteFixture(fixture);
    }
  }

  private boolean createBranch(Long userId, Long tenantId, String branchName) {
    try {
      branchService.create(userId, tenantId, branchName, null);
      return true;
    } catch (BusinessException exception) {
      assertThat(exception.getErrorCode()).isEqualTo(OrganizationErrorCode.BRANCH_CONFLICT);
      return false;
    }
  }

  private Fixture createFixture(String suffix) {
    return transactionTemplate.execute(
        status -> {
          Tenant tenant = tenantRepository.save(Tenant.create("Concurrency-" + suffix));

          User user =
              userRepository.save(
                  User.createVerified("branch-" + suffix + "@example.com", "管理者", JOINED_AT));

          tenantMembershipRepository.save(
              TenantMembership.join(tenant.getId(), user.getId(), TenantRole.HQ_ADMIN, JOINED_AT));

          return new Fixture(tenant.getId(), user.getId());
        });
  }

  private void deleteFixture(Fixture fixture) {
    transactionTemplate.executeWithoutResult(
        status -> {
          jdbcTemplate.update("DELETE FROM boards WHERE tenant_id = ?", fixture.tenantId());
          jdbcTemplate.update("DELETE FROM branches WHERE tenant_id = ?", fixture.tenantId());

          jdbcTemplate.update(
              "DELETE FROM tenant_memberships WHERE tenant_id = ?", fixture.tenantId());

          jdbcTemplate.update("DELETE FROM tenants WHERE id = ?", fixture.tenantId());

          userRepository.deleteById(fixture.userId());
        });
  }

  private record Fixture(Long tenantId, Long userId) {}
}
