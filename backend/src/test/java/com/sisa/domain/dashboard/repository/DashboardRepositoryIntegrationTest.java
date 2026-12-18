package com.sisa.domain.dashboard.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.sisa.domain.dashboard.dto.DashboardBranchCount;
import com.sisa.domain.task.entity.Task;
import com.sisa.domain.task.entity.TaskAssignment;
import com.sisa.domain.task.entity.TaskAssignmentStatus;
import com.sisa.domain.task.repository.TaskAssignmentRepository;
import com.sisa.domain.task.repository.TaskRepository;
import com.sisa.global.config.JpaAuditingConfig;
import java.time.LocalDateTime;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

@Testcontainers
@DataJpaTest
@Import(JpaAuditingConfig.class)
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class DashboardRepositoryIntegrationTest {

  @Container
  static final MySQLContainer mysql =
      new MySQLContainer(DockerImageName.parse("mysql:8.4"))
          .withDatabaseName("sisa_test")
          .withUsername("test")
          .withPassword("test");

  @DynamicPropertySource
  static void configureProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", mysql::getJdbcUrl);
    registry.add("spring.datasource.username", mysql::getUsername);
    registry.add("spring.datasource.password", mysql::getPassword);
    registry.add("spring.datasource.driver-class-name", mysql::getDriverClassName);
  }

  @Autowired private DashboardRepository dashboardRepository;
  @Autowired private TaskRepository taskRepository;
  @Autowired private TaskAssignmentRepository taskAssignmentRepository;
  @Autowired private JdbcTemplate jdbcTemplate;

  @Test
  @DisplayName("HQ_ADMIN은 활성 지점의 작업 배정 상태별 집계를 조회한다")
  void findBranchCountsForHqAdmin() {
    LocalDateTime now = LocalDateTime.now();

    jdbcTemplate.update(
        """
            INSERT INTO users
            (id, email, display_name, status, email_verified_at, created_at, updated_at)
            VALUES (1, 'dashboard-test@example.com', '대시보드 사용자',
                    'ACTIVE', ?, ?, ?)
            """,
        now,
        now,
        now);

    jdbcTemplate.update(
        """
            INSERT INTO tenants (id, name, created_at, updated_at)
            VALUES (1, '대시보드 테스트 회사', ?, ?)
            """,
        now,
        now);

    jdbcTemplate.update(
        """
            INSERT INTO tenant_memberships
            (id, tenant_id, user_id, role, status, joined_at, created_at, updated_at)
            VALUES (1, 1, 1, 'HQ_ADMIN', 'ACTIVE', ?, ?, ?)
            """,
        now,
        now,
        now);

    jdbcTemplate.update(
        """
            INSERT INTO branches
            (id, tenant_id, name, address, status, created_at, updated_at)
            VALUES (1, 1, '대시보드 테스트 지점', '서울', 'ACTIVE', ?, ?)
            """,
        now,
        now);

    jdbcTemplate.update(
        """
            INSERT INTO branch_memberships
            (id, tenant_id, branch_id, tenant_membership_id,
             role, status, assigned_at, unassigned_at, created_at, updated_at)
            VALUES (1, 1, 1, 1, 'MANAGER', 'ACTIVE', ?, NULL, ?, ?)
            """,
        now,
        now,
        now);

    saveAssignment(now, TaskAssignmentStatus.ASSIGNED);
    saveAssignment(now, TaskAssignmentStatus.IN_REVIEW);
    saveAssignment(now, TaskAssignmentStatus.APPROVED);
    saveAssignment(now, TaskAssignmentStatus.REJECTED);
    saveAssignment(now, TaskAssignmentStatus.CANCELLED);

    var result =
        dashboardRepository.findBranchCounts(1L, true, false, false, Set.of(-1L), Set.of(-1L), 1L);

    assertThat(result).hasSize(1);

    DashboardBranchCount count = result.get(0);
    assertThat(count.branchId()).isEqualTo(1L);
    assertThat(count.branchName()).isEqualTo("대시보드 테스트 지점");
    assertThat(count.totalCount()).isEqualTo(5L);
    assertThat(count.assignedCount()).isEqualTo(1L);
    assertThat(count.inReviewCount()).isEqualTo(1L);
    assertThat(count.approvedCount()).isEqualTo(1L);
    assertThat(count.rejectedCount()).isEqualTo(1L);
    assertThat(count.cancelledCount()).isEqualTo(1L);
  }

  private void saveAssignment(LocalDateTime now, TaskAssignmentStatus status) {
    Task task =
        taskRepository.saveAndFlush(Task.create(1L, 1L, "대시보드 작업", "상태 집계 테스트", now.plusDays(7)));

    TaskAssignment assignment = TaskAssignment.create(1L, task.getId(), 1L, 1L, 1L, now);
    assignment.changeStatus(status);
    taskAssignmentRepository.saveAndFlush(assignment);
  }
}
