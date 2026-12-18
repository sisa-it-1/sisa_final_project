package com.sisa.domain.task.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.sisa.domain.task.entity.Task;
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
class TaskRepositoryIntegrationTest {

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

  @Autowired private TaskRepository taskRepository;
  @Autowired private JdbcTemplate jdbcTemplate;

  @Test
  @DisplayName("테넌트에 속한 작업을 저장하고 조회할 수 있다")
  void saveAndFindTask() {
    LocalDateTime now = LocalDateTime.now();

    jdbcTemplate.update(
        """
        INSERT INTO users
        (id, email, display_name, status, email_verified_at, created_at, updated_at)
        VALUES (1, 'task-test@example.com', '테스트 사용자',
                'ACTIVE', ?, ?, ?)
        """,
        now,
        now,
        now);

    jdbcTemplate.update(
        """
        INSERT INTO tenants
        (id, name, created_at, updated_at)
        VALUES (1, '테스트 회사', ?, ?)
        """,
        now,
        now);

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

    Task task = Task.create(1L, 1L, "테스트 작업", "테스트 작업 내용", now.plusDays(7));

    Task savedTask = taskRepository.save(task);

    Task foundTask = taskRepository.findByTenantIdAndId(1L, savedTask.getId()).orElseThrow();

    assertThat(foundTask.getId()).isEqualTo(savedTask.getId());
    assertThat(foundTask.getTitle()).isEqualTo("테스트 작업");
    assertThat(foundTask.getContent()).isEqualTo("테스트 작업 내용");
    assertThat(foundTask.getTenantId()).isEqualTo(1L);
  }
}
