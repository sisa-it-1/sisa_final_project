package com.sisa.domain.task.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.sisa.domain.organization.entity.OrganizationStatus;
import com.sisa.domain.organization.entity.Tenant;
import com.sisa.domain.organization.repository.TenantRepository;
import com.sisa.domain.task.dto.TaskCreateRequest;
import com.sisa.domain.task.dto.TaskResponse;
import com.sisa.domain.task.dto.TaskUpdateRequest;
import com.sisa.domain.task.entity.Task;
import com.sisa.domain.task.entity.TaskStatus;
import com.sisa.domain.task.error.TaskErrorCode;
import com.sisa.domain.task.repository.TaskRepository;
import com.sisa.global.error.BusinessException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

@ExtendWith(MockitoExtension.class)
class TaskServiceTest {

  @Mock private TaskRepository taskRepository;

  @Mock private TenantRepository tenantRepository;

  @InjectMocks private TaskService taskService;

  private TaskActor hqAdmin;

  @BeforeEach
  void setUp() {
    hqAdmin = new TaskActor(1L, 10L, TaskRole.HQ_ADMIN);
  }

  @Test
  @DisplayName("HQ_ADMIN은 업무를 등록할 수 있다")
  void createTask() {
    when(tenantRepository.findByIdAndStatus(10L, OrganizationStatus.ACTIVE))
        .thenReturn(Optional.of(Tenant.create("Test Company")));

    LocalDateTime dueAt = LocalDateTime.now().plusDays(1);
    TaskCreateRequest request = new TaskCreateRequest("Test task", "Content", dueAt);

    when(taskRepository.save(any(Task.class))).thenAnswer(invocation -> invocation.getArgument(0));

    var response = taskService.create(hqAdmin, request);

    assertThat(response.title()).isEqualTo("Test task");
    assertThat(response.status()).isEqualTo(TaskStatus.DRAFT);
    verify(taskRepository).save(any(Task.class));
  }

  @Test
  @DisplayName("일반 직원은 업무를 등록할 수 없다")
  void createTaskDeniedForStaff() {
    TaskActor staff = new TaskActor(2L, 10L, TaskRole.STAFF);
    TaskCreateRequest request =
        new TaskCreateRequest("Test task", "Content", LocalDateTime.now().plusDays(1));

    assertThatThrownBy(() -> taskService.create(staff, request))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).getErrorCode())
        .isEqualTo(TaskErrorCode.TASK_ACCESS_DENIED);

    verify(taskRepository, never()).save(any());
  }

  @Test
  @DisplayName("버전이 다르면 초안을 수정할 수 없다")
  void updateDraftWithVersionConflict() {
    when(tenantRepository.findByIdAndStatus(10L, OrganizationStatus.ACTIVE))
        .thenReturn(Optional.of(Tenant.create("Test Company")));

    Task task = Task.create(10L, 1L, "Original", "Content", LocalDateTime.now().plusDays(1));

    when(taskRepository.findForUpdate(10L, 100L)).thenReturn(Optional.of(task));

    TaskUpdateRequest request = new TaskUpdateRequest(99L, "Changed", null, null);

    assertThatThrownBy(() -> taskService.updateDraft(hqAdmin, 100L, request))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).getErrorCode())
        .isEqualTo(TaskErrorCode.TASK_VERSION_CONFLICT);
  }

  @Test
  @DisplayName("HQ_ADMIN은 업무 상세를 조회할 수 있다")
  void getDetailSuccess() {
    when(tenantRepository.findByIdAndStatus(10L, OrganizationStatus.ACTIVE))
        .thenReturn(Optional.of(Tenant.create("Test Company")));

    Task task = Task.create(10L, 1L, "Test task", "Content", LocalDateTime.now().plusDays(1));

    when(taskRepository.findByTenantIdAndId(10L, 100L)).thenReturn(Optional.of(task));

    TaskResponse response = taskService.getDetail(hqAdmin, 100L);

    assertThat(response.title()).isEqualTo("Test task");
    verify(taskRepository).findByTenantIdAndId(10L, 100L);
  }

  @Test
  @DisplayName("존재하지 않는 업무 상세 조회는 실패한다")
  void getDetailNotFound() {
    when(tenantRepository.findByIdAndStatus(10L, OrganizationStatus.ACTIVE))
        .thenReturn(Optional.of(Tenant.create("Test Company")));

    when(taskRepository.findByTenantIdAndId(10L, 999L)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> taskService.getDetail(hqAdmin, 999L))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).getErrorCode())
        .isEqualTo(TaskErrorCode.TASK_NOT_FOUND);
  }

  @Test
  @DisplayName("존재하지 않는 업무는 수정할 수 없다")
  void updateDraftNotFound() {
    when(tenantRepository.findByIdAndStatus(10L, OrganizationStatus.ACTIVE))
        .thenReturn(Optional.of(Tenant.create("Test Company")));

    when(taskRepository.findForUpdate(10L, 999L)).thenReturn(Optional.empty());

    TaskUpdateRequest request = new TaskUpdateRequest(0L, "Changed", null, null);

    assertThatThrownBy(() -> taskService.updateDraft(hqAdmin, 999L, request))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).getErrorCode())
        .isEqualTo(TaskErrorCode.TASK_NOT_FOUND);

    verify(taskRepository).findForUpdate(10L, 999L);
  }

  @Test
  @DisplayName("HQ_ADMIN은 업무 목록을 조회할 수 있다")
  void getListSuccess() {
    when(tenantRepository.findByIdAndStatus(10L, OrganizationStatus.ACTIVE))
        .thenReturn(Optional.of(Tenant.create("Test Company")));

    Task task = Task.create(10L, 1L, "Test task", "Content", LocalDateTime.now().plusDays(1));

    when(taskRepository.findAllByTenantIdOrderByCreatedAtDescIdDesc(
            eq(10L), any(PageRequest.class)))
        .thenReturn(new PageImpl<>(List.of(task)));

    var response = taskService.getList(hqAdmin, null, PageRequest.of(0, 10));

    assertThat(response.getContent()).hasSize(1);
    assertThat(response.getContent().get(0).title()).isEqualTo("Test task");
  }

  @Test
  @DisplayName("일반 직원은 업무 상세 조회를 할 수 없다")
  void getDetailDeniedForStaff() {
    TaskActor staff = new TaskActor(2L, 10L, TaskRole.STAFF);

    assertThatThrownBy(() -> taskService.getDetail(staff, 100L))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).getErrorCode())
        .isEqualTo(TaskErrorCode.TASK_ACCESS_DENIED);

    verifyNoInteractions(tenantRepository, taskRepository);
  }

  @Test
  @DisplayName("과거 마감일로 업무를 등록할 수 없다")
  void createTaskWithPastDueAt() {
    when(tenantRepository.findByIdAndStatus(10L, OrganizationStatus.ACTIVE))
        .thenReturn(Optional.of(Tenant.create("Test Company")));

    TaskCreateRequest request =
        new TaskCreateRequest("Test task", "Content", LocalDateTime.now().minusDays(1));

    assertThatThrownBy(() -> taskService.create(hqAdmin, request))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).getErrorCode())
        .isEqualTo(TaskErrorCode.TASK_INVALID_DUE_AT);

    verify(taskRepository, never()).save(any(Task.class));
  }

  @Test
  @DisplayName("과거 마감일로 업무를 수정할 수 없다")
  void updateDraftWithPastDueAt() {
    when(tenantRepository.findByIdAndStatus(10L, OrganizationStatus.ACTIVE))
        .thenReturn(Optional.of(Tenant.create("Test Company")));

    Task task = Task.create(10L, 1L, "Original", "Content", LocalDateTime.now().plusDays(1));

    when(taskRepository.findForUpdate(10L, 100L)).thenReturn(Optional.of(task));

    TaskUpdateRequest request =
        new TaskUpdateRequest(
            task.getVersion(), "Changed", "Changed content", LocalDateTime.now().minusDays(1));

    assertThatThrownBy(() -> taskService.updateDraft(hqAdmin, 100L, request))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).getErrorCode())
        .isEqualTo(TaskErrorCode.TASK_INVALID_DUE_AT);
  }

  @Test
  @DisplayName("게시된 업무는 수정할 수 없다")
  void updatePublishedTaskDenied() {
    when(tenantRepository.findByIdAndStatus(10L, OrganizationStatus.ACTIVE))
        .thenReturn(Optional.of(Tenant.create("Test Company")));

    Task task = Task.create(10L, 1L, "Original", "Content", LocalDateTime.now().plusDays(1));

    task.publish(LocalDateTime.now());

    when(taskRepository.findForUpdate(10L, 100L)).thenReturn(Optional.of(task));

    TaskUpdateRequest request =
        new TaskUpdateRequest(
            task.getVersion(), "Changed", "Changed content", LocalDateTime.now().plusDays(2));

    assertThatThrownBy(() -> taskService.updateDraft(hqAdmin, 100L, request))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).getErrorCode())
        .isEqualTo(TaskErrorCode.TASK_INVALID_STATUS);
  }

  @Test
  @DisplayName("비활성 테넌트에는 업무를 등록할 수 없다")
  void createTaskDeniedForInactiveTenant() {
    when(tenantRepository.findByIdAndStatus(10L, OrganizationStatus.ACTIVE))
        .thenReturn(Optional.empty());

    TaskCreateRequest request =
        new TaskCreateRequest("Test task", "Content", LocalDateTime.now().plusDays(1));

    assertThatThrownBy(() -> taskService.create(hqAdmin, request))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).getErrorCode())
        .isEqualTo(TaskErrorCode.TASK_ACCESS_DENIED);

    verify(taskRepository, never()).save(any(Task.class));
  }

  @Test
  @DisplayName("빈 제목으로 업무를 등록할 수 없다")
  void createTaskWithBlankTitle() {
    when(tenantRepository.findByIdAndStatus(10L, OrganizationStatus.ACTIVE))
        .thenReturn(Optional.of(Tenant.create("Test Company")));

    TaskCreateRequest request =
        new TaskCreateRequest("   ", "Content", LocalDateTime.now().plusDays(1));

    assertThatThrownBy(() -> taskService.create(hqAdmin, request))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).getErrorCode())
        .isEqualTo(TaskErrorCode.TASK_INVALID_TITLE);

    verify(taskRepository, never()).save(any(Task.class));
  }

  @Test
  @DisplayName("10,000자를 초과하는 내용으로 업무를 등록할 수 없다")
  void createTaskWithTooLongContent() {
    when(tenantRepository.findByIdAndStatus(10L, OrganizationStatus.ACTIVE))
        .thenReturn(Optional.of(Tenant.create("Test Company")));

    TaskCreateRequest request =
        new TaskCreateRequest("Test task", "a".repeat(10001), LocalDateTime.now().plusDays(1));

    assertThatThrownBy(() -> taskService.create(hqAdmin, request))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).getErrorCode())
        .isEqualTo(TaskErrorCode.TASK_INVALID_CONTENT);

    verify(taskRepository, never()).save(any(Task.class));
  }

  @Test
  @DisplayName("빈 제목으로 업무를 수정할 수 없다")
  void updateDraftWithBlankTitle() {
    when(tenantRepository.findByIdAndStatus(10L, OrganizationStatus.ACTIVE))
        .thenReturn(Optional.of(Tenant.create("Test Company")));

    Task task = Task.create(10L, 1L, "Original", "Content", LocalDateTime.now().plusDays(1));

    when(taskRepository.findForUpdate(10L, 100L)).thenReturn(Optional.of(task));

    TaskUpdateRequest request = new TaskUpdateRequest(task.getVersion(), "   ", null, null);

    assertThatThrownBy(() -> taskService.updateDraft(hqAdmin, 100L, request))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).getErrorCode())
        .isEqualTo(TaskErrorCode.TASK_INVALID_TITLE);
  }

  @Test
  @DisplayName("10,000자를 초과하는 내용으로 업무를 수정할 수 없다")
  void updateDraftWithTooLongContent() {
    when(tenantRepository.findByIdAndStatus(10L, OrganizationStatus.ACTIVE))
        .thenReturn(Optional.of(Tenant.create("Test Company")));

    Task task = Task.create(10L, 1L, "Original", "Content", LocalDateTime.now().plusDays(1));

    when(taskRepository.findForUpdate(10L, 100L)).thenReturn(Optional.of(task));

    TaskUpdateRequest request =
        new TaskUpdateRequest(task.getVersion(), null, "a".repeat(10001), null);

    assertThatThrownBy(() -> taskService.updateDraft(hqAdmin, 100L, request))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).getErrorCode())
        .isEqualTo(TaskErrorCode.TASK_INVALID_CONTENT);
  }
}
