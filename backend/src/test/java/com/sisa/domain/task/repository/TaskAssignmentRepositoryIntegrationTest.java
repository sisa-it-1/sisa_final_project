package com.sisa.domain.task.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.sisa.domain.task.entity.Task;
import com.sisa.domain.task.entity.TaskAssignment;
import com.sisa.domain.task.entity.TaskAssignmentStatus;
import com.sisa.global.config.JpaAuditingConfig;
import java.time.LocalDateTime;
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
class TaskAssignmentRepositoryIntegrationTest {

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

  @Autowired private TaskAssignmentRepository taskAssignmentRepository;

  @Autowired private TaskRepository taskRepository;

  @Autowired private JdbcTemplate jdbcTemplate;

  @Test
  @DisplayName("테넌트에 속한 작업 배정을 저장하고 조회할 수 있다")
  void saveAndFindTaskAssignment() {
    LocalDateTime now = LocalDateTime.now();

    // 사용자 등록
    jdbcTemplate.update(
        """
            INSERT INTO users
            (id, email, display_name, status, email_verified_at, created_at, updated_at)
            VALUES (1, 'assignment-test@example.com', '테스트 사용자',
                    'ACTIVE', ?, ?, ?)
            """,
        now,
        now,
        now);

    // 테넌트 등록
    jdbcTemplate.update(
        """
            INSERT INTO tenants
            (id, name, created_at, updated_at)
            VALUES (1, '테스트 회사', ?, ?)
            """,
        now,
        now);

    // 테넌트 멤버십 등록
    jdbcTemplate.update(
        """
            INSERT INTO tenant_memberships
            (id, tenant_id, user_id, role, status,
             joined_at, created_at, updated_at)
            VALUES (1, 1, 1, 'HQ_ADMIN', 'ACTIVE', ?, ?, ?)
            """,
        now,
        now,
        now);

    // 지점 등록
    jdbcTemplate.update(
        """
            INSERT INTO branches
            (id, tenant_id, name, address, status, created_at, updated_at)
            VALUES (1, 1, '테스트 지점', '서울', 'ACTIVE', ?, ?)
            """,
        now,
        now);

    // 지점 멤버십 등록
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

    // 작업 등록
    Task task = Task.create(1L, 1L, "테스트 작업", "작업 배정 테스트", now.plusDays(7));

    Task savedTask = taskRepository.save(task);

    // 작업 배정 생성
    TaskAssignment assignment = TaskAssignment.create(1L, savedTask.getId(), 1L, 1L, 1L, now);

    // 작업 배정 저장
    TaskAssignment savedAssignment = taskAssignmentRepository.save(assignment);

    // 테넌트 ID와 배정 ID로 조회
    TaskAssignment foundAssignment =
        taskAssignmentRepository.findByTenantIdAndId(1L, savedAssignment.getId()).orElseThrow();

    // 결과 검증
    assertThat(foundAssignment.getId()).isEqualTo(savedAssignment.getId());

    assertThat(foundAssignment.getTenantId()).isEqualTo(1L);
    assertThat(foundAssignment.getTaskId()).isEqualTo(savedTask.getId());
    assertThat(foundAssignment.getBranchId()).isEqualTo(1L);
    assertThat(foundAssignment.getTenantMembershipId()).isEqualTo(1L);
    assertThat(foundAssignment.getAssignedBy()).isEqualTo(1L);
    assertThat(foundAssignment.getStatus()).isEqualTo(TaskAssignmentStatus.ASSIGNED);
  }
}
