package com.sisa.domain.task.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.organization.error.OrganizationErrorCode;
import com.sisa.domain.organization.service.MembershipAccessService;
import com.sisa.domain.task.dto.TaskCancelResponse;
import com.sisa.domain.task.dto.TaskPublishRequest;
import com.sisa.domain.task.dto.TaskPublishResponse;
import com.sisa.domain.task.dto.TaskUpdateRequest;
import com.sisa.domain.task.entity.Task;
import com.sisa.domain.task.entity.TaskAssignment;
import com.sisa.domain.task.entity.TaskAssignmentStatus;
import com.sisa.domain.task.entity.TaskStatus;
import com.sisa.domain.task.error.TaskErrorCode;
import com.sisa.domain.task.repository.TaskAssignmentRepository;
import com.sisa.domain.task.repository.TaskRepository;
import com.sisa.domain.user.entity.UserStatus;
import com.sisa.global.config.JpaAuditingConfig;
import com.sisa.global.error.BusinessException;
import com.sisa.global.security.AuthenticatedUser;
import com.sisa.global.security.TenantContext;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

@Testcontainers
@DataJpaTest
@Import({
  JpaAuditingConfig.class,
  MembershipAccessService.class,
  TaskActorResolver.class,
  TaskPublishService.class,
  TaskService.class
})
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class TaskPublishServiceIntegrationTest {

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

  @Autowired private TaskPublishService taskPublishService;

  @Autowired private TaskActorResolver taskActorResolver;

  @Autowired private TaskService taskService;

  @Autowired private TaskRepository taskRepository;

  @Autowired private TaskAssignmentRepository taskAssignmentRepository;

  @Autowired private JdbcTemplate jdbcTemplate;

  private Task savedTask;

  private TaskActor actor;

  @BeforeEach
  void setUp() {
    deleteTestData();
    insertTestData();

    LocalDateTime now = LocalDateTime.now();

    savedTask =
        taskRepository.saveAndFlush(Task.create(1L, 1L, "테스트 작업", "작업 발행 통합 테스트", now.plusDays(7)));

    actor = new TaskActor(1L, 1L, TaskRole.HQ_ADMIN);
  }

  @Test
  @DisplayName("정상 발행 시 작업 상태가 변경되고 지점별 배정이 생성된다")
  void publishTaskSuccessfully() {
    // given
    TaskPublishRequest request = new TaskPublishRequest(List.of(101L), 0L);

    // when
    TaskPublishResponse response = taskPublishService.publish(actor, savedTask.getId(), request);

    // then
    Task publishedTask = taskRepository.findByTenantIdAndId(1L, savedTask.getId()).orElseThrow();

    List<TaskAssignment> assignments =
        taskAssignmentRepository.findAllByTenantIdAndTaskIdOrderByIdAsc(1L, savedTask.getId());

    assertThat(response.taskId()).isEqualTo(savedTask.getId());
    assertThat(response.status()).isEqualTo(TaskStatus.PUBLISHED);
    assertThat(response.version()).isEqualTo(1L);
    assertThat(response.assignmentIds()).hasSize(1);

    assertThat(publishedTask.getStatus()).isEqualTo(TaskStatus.PUBLISHED);
    assertThat(assignments).hasSize(1);
    assertThat(assignments.get(0).getBranchId()).isEqualTo(101L);
    assertThat(assignments.get(0).getStatus()).isEqualTo(TaskAssignmentStatus.ASSIGNED);
    assertThat(assignments.get(0).getAssignedBy()).isEqualTo(1L);
    assertThat(assignments.get(0).getTenantMembershipId()).isNull();
  }

  @Test
  @DisplayName("중복된 지점 ID로 발행하면 실패하고 배정은 생성되지 않는다")
  void publishFailsWhenBranchIdsAreDuplicated() {
    // given
    TaskPublishRequest request = new TaskPublishRequest(List.of(101L, 101L), 0L);

    // when & then
    assertThatThrownBy(() -> taskPublishService.publish(actor, savedTask.getId(), request))
        .isInstanceOf(RuntimeException.class);

    Task unchangedTask = taskRepository.findByTenantIdAndId(1L, savedTask.getId()).orElseThrow();

    List<TaskAssignment> assignments =
        taskAssignmentRepository.findAllByTenantIdAndTaskIdOrderByIdAsc(1L, savedTask.getId());

    assertThat(unchangedTask.getStatus()).isEqualTo(TaskStatus.DRAFT);
    assertThat(assignments).isEmpty();
  }

  @Test
  @DisplayName("비활성 지점으로 발행하면 실패하고 작업 상태가 유지된다")
  void publishFailsWhenBranchIsInactive() {
    TaskPublishRequest request = new TaskPublishRequest(List.of(101L, 102L), 0L);

    assertThatThrownBy(() -> taskPublishService.publish(actor, savedTask.getId(), request))
        .isInstanceOfSatisfying(
            BusinessException.class,
            error -> assertThat(error.getErrorCode()).isEqualTo(OrganizationErrorCode.NOT_FOUND));

    Task unchangedTask = taskRepository.findByTenantIdAndId(1L, savedTask.getId()).orElseThrow();

    List<TaskAssignment> assignments =
        taskAssignmentRepository.findAllByTenantIdAndTaskIdOrderByIdAsc(1L, savedTask.getId());

    assertThat(unchangedTask.getStatus()).isEqualTo(TaskStatus.DRAFT);
    assertThat(assignments).isEmpty();
  }

  @Test
  @DisplayName("다른 테넌트의 지점으로 발행하면 실패하고 배정은 생성되지 않는다")
  void publishFailsWhenBranchBelongsToAnotherTenant() {
    // given
    TaskPublishRequest request = new TaskPublishRequest(List.of(201L), 0L);

    // when & then
    assertThatThrownBy(() -> taskPublishService.publish(actor, savedTask.getId(), request))
        .isInstanceOf(RuntimeException.class);

    Task unchangedTask = taskRepository.findByTenantIdAndId(1L, savedTask.getId()).orElseThrow();

    List<TaskAssignment> assignments =
        taskAssignmentRepository.findAllByTenantIdAndTaskIdOrderByIdAsc(1L, savedTask.getId());

    assertThat(unchangedTask.getStatus()).isEqualTo(TaskStatus.DRAFT);
    assertThat(assignments).isEmpty();
  }

  @Test
  @DisplayName("DRAFT 작업은 정상적으로 취소할 수 있다")
  void cancelDraftTaskSuccessfully() {
    // given
    Long taskId = savedTask.getId();

    // when
    TaskCancelResponse response = taskPublishService.cancel(actor, taskId, 0L);

    // then
    Task cancelledTask = taskRepository.findByTenantIdAndId(1L, taskId).orElseThrow();

    assertThat(response.id()).isEqualTo(taskId);
    assertThat(response.status()).isEqualTo(TaskStatus.CANCELLED);
    assertThat(response.version()).isEqualTo(1L);

    assertThat(cancelledTask.getStatus()).isEqualTo(TaskStatus.CANCELLED);
    assertThat(cancelledTask.getVersion()).isEqualTo(1L);
  }

  @Test
  @DisplayName("PUBLISHED 작업은 보고서 이력 검증이 준비되지 않아 취소할 수 없다")
  void cancelPublishedTaskFails() {
    // given
    TaskPublishResponse publishResponse =
        taskPublishService.publish(
            actor, savedTask.getId(), new TaskPublishRequest(List.of(101L), 0L));

    // when & then
    assertThatThrownBy(
            () -> taskPublishService.cancel(actor, savedTask.getId(), publishResponse.version()))
        .isInstanceOf(RuntimeException.class);

    Task unchangedTask = taskRepository.findByTenantIdAndId(1L, savedTask.getId()).orElseThrow();

    List<TaskAssignment> assignments =
        taskAssignmentRepository.findAllByTenantIdAndTaskIdOrderByIdAsc(1L, savedTask.getId());

    assertThat(unchangedTask.getStatus()).isEqualTo(TaskStatus.PUBLISHED);
    assertThat(assignments).hasSize(1);
    assertThat(assignments.get(0).getStatus()).isEqualTo(TaskAssignmentStatus.ASSIGNED);
  }

  @Test
  @DisplayName("잘못된 버전으로 발행하면 버전 충돌이 발생한다")
  void publishFailsWhenVersionDoesNotMatch() {
    // given
    TaskPublishRequest request = new TaskPublishRequest(List.of(101L), 99L);

    // when & then
    assertThatThrownBy(() -> taskPublishService.publish(actor, savedTask.getId(), request))
        .isInstanceOf(RuntimeException.class);

    Task unchangedTask = taskRepository.findByTenantIdAndId(1L, savedTask.getId()).orElseThrow();

    assertThat(unchangedTask.getStatus()).isEqualTo(TaskStatus.DRAFT);
    assertThat(
            taskAssignmentRepository.findAllByTenantIdAndTaskIdOrderByIdAsc(1L, savedTask.getId()))
        .isEmpty();
  }

  @Test
  @DisplayName("이미 발행된 작업은 다시 발행할 수 없다")
  void publishFailsWhenTaskIsAlreadyPublished() {
    // given
    TaskPublishResponse firstResponse =
        taskPublishService.publish(
            actor, savedTask.getId(), new TaskPublishRequest(List.of(101L), 0L));

    // when & then
    assertThatThrownBy(
            () ->
                taskPublishService.publish(
                    actor,
                    savedTask.getId(),
                    new TaskPublishRequest(List.of(101L), firstResponse.version())))
        .isInstanceOf(RuntimeException.class);

    Task publishedTask = taskRepository.findByTenantIdAndId(1L, savedTask.getId()).orElseThrow();

    assertThat(publishedTask.getStatus()).isEqualTo(TaskStatus.PUBLISHED);

    assertThat(
            taskAssignmentRepository.findAllByTenantIdAndTaskIdOrderByIdAsc(1L, savedTask.getId()))
        .hasSize(1);
  }

  @Test
  void deniesCrossContextAccessEvenWhenUserIsHqAdminInBothTenants() {
    var selectedTenant =
        new AuthenticatedUser(
            1L, "task-test@example.com", "작업 테스트", UserStatus.ACTIVE, TenantContext.tenant(1L));
    var otherTenant =
        new AuthenticatedUser(
            1L, "task-test@example.com", "작업 테스트", UserStatus.ACTIVE, TenantContext.tenant(2L));

    assertThat(taskActorResolver.resolve(selectedTenant, 1L)).isEqualTo(actor);
    assertThat(taskActorResolver.resolve(otherTenant, 2L).tenantId()).isEqualTo(2L);
    assertThatThrownBy(() -> taskActorResolver.resolve(selectedTenant, 2L))
        .isInstanceOfSatisfying(
            BusinessException.class,
            error -> assertThat(error.getErrorCode()).isEqualTo(TaskErrorCode.TASK_ACCESS_DENIED));
  }

  @Test
  void sharedPolicyRejectsDistributionByMember() {
    jdbcTemplate.update("UPDATE tenant_memberships SET role = 'MEMBER' WHERE id = 1");
    var request = new TaskPublishRequest(List.of(101L), savedTask.getVersion());

    assertThatThrownBy(() -> taskPublishService.publish(actor, savedTask.getId(), request))
        .isInstanceOfSatisfying(
            BusinessException.class,
            error ->
                assertThat(error.getErrorCode())
                    .isEqualTo(OrganizationErrorCode.MEMBERSHIP_REQUIRED));
    assertThat(taskRepository.findByTenantIdAndId(1L, savedTask.getId()).orElseThrow().getStatus())
        .isEqualTo(TaskStatus.DRAFT);
    assertThat(
            taskAssignmentRepository.findAllByTenantIdAndTaskIdOrderByIdAsc(1L, savedTask.getId()))
        .isEmpty();
  }

  @Test
  void rollsBackTaskPublicationIfAssignmentInsertFails() {
    var existing =
        taskAssignmentRepository.saveAndFlush(
            TaskAssignment.create(
                1L, savedTask.getId(), 101L, null, actor.userId(), LocalDateTime.now()));
    var request = new TaskPublishRequest(List.of(101L), savedTask.getVersion());

    assertThatThrownBy(() -> taskPublishService.publish(actor, savedTask.getId(), request))
        .isInstanceOf(DataIntegrityViolationException.class);
    Task persisted = taskRepository.findByTenantIdAndId(1L, savedTask.getId()).orElseThrow();
    assertThat(persisted.getStatus()).isEqualTo(TaskStatus.DRAFT);
    assertThat(persisted.getVersion()).isEqualTo(savedTask.getVersion());
    assertThat(
            taskAssignmentRepository.findAllByTenantIdAndTaskIdOrderByIdAsc(1L, savedTask.getId()))
        .extracting(TaskAssignment::getId)
        .containsExactly(existing.getId());
  }

  @Test
  void returnsPersistedDraftVersionAndRejectsStaleUpdate() {
    var response =
        taskService.updateDraft(
            actor,
            savedTask.getId(),
            new TaskUpdateRequest(savedTask.getVersion(), "새 제목", null, null));
    Task persisted = taskRepository.findByTenantIdAndId(1L, savedTask.getId()).orElseThrow();

    assertThat(response.version())
        .isEqualTo(persisted.getVersion())
        .isEqualTo(savedTask.getVersion() + 1);
    assertThat(persisted.getTitle()).isEqualTo("새 제목");
    assertThatThrownBy(
            () ->
                taskService.updateDraft(
                    actor,
                    savedTask.getId(),
                    new TaskUpdateRequest(savedTask.getVersion(), "오래된 요청", null, null)))
        .isInstanceOfSatisfying(
            BusinessException.class,
            error ->
                assertThat(error.getErrorCode()).isEqualTo(TaskErrorCode.TASK_VERSION_CONFLICT));
  }

  private void insertTestData() {
    jdbcTemplate.update(
        """
      INSERT INTO users
        (id, email, display_name, status, email_verified_at, created_at, updated_at)
      VALUES
        (1, 'task-test@example.com', '작업 테스트', 'ACTIVE', NOW(), NOW(), NOW())
      """);

    jdbcTemplate.update(
        """
      INSERT INTO tenants (id, name, created_at, updated_at)
      VALUES (1, '테스트 테넌트', NOW(), NOW()),
             (2, '다른 테넌트', NOW(), NOW())
      """);

    jdbcTemplate.update(
        """
      INSERT INTO tenant_memberships
        (id, tenant_id, user_id, role, status, joined_at, created_at, updated_at)
      VALUES
        (1, 1, 1, 'HQ_ADMIN', 'ACTIVE', NOW(), NOW(), NOW()),
        (2, 2, 1, 'HQ_ADMIN', 'ACTIVE', NOW(), NOW(), NOW())
      """);

    jdbcTemplate.update(
        """
      INSERT INTO branches
        (id, tenant_id, name, address, status, created_at, updated_at)
      VALUES
        (101, 1, '활성 지점', '서울시', 'ACTIVE', NOW(), NOW()),
        (102, 1, '비활성 지점', '부산시', 'INACTIVE', NOW(), NOW()),
        (201, 2, '다른 테넌트 지점', '대구시', 'ACTIVE', NOW(), NOW())
      """);
  }

  private void deleteTestData() {
    jdbcTemplate.update("DELETE FROM task_assignments");
    jdbcTemplate.update("DELETE FROM tasks");
    jdbcTemplate.update("DELETE FROM branch_memberships");
    jdbcTemplate.update("DELETE FROM branches");
    jdbcTemplate.update("DELETE FROM tenant_memberships");
    jdbcTemplate.update("DELETE FROM tenants");
    jdbcTemplate.update("DELETE FROM users");
  }
}
