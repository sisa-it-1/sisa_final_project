package com.sisa.domain.task.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;

import com.sisa.domain.organization.access.BranchAction;
import com.sisa.domain.organization.access.MembershipAccess;
import com.sisa.domain.task.entity.Task;
import com.sisa.domain.task.entity.TaskAssignment;
import com.sisa.domain.task.entity.TaskAssignmentStatus;
import com.sisa.domain.task.repository.TaskAssignmentRepository;
import com.sisa.domain.task.repository.TaskRepository;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class AssignmentTransitionServiceTest {

  @Mock private TaskAssignmentRepository assignmentRepository;

  @Mock private TaskRepository taskRepository;

  @Mock private MembershipAccess membershipAccess;

  @InjectMocks private AssignmentTransitionService service;

  private Task task;
  private TaskAssignment assignment;

  @BeforeEach
  void setUp() {
    LocalDateTime now = LocalDateTime.now();

    task = Task.create(1L, 1L, "T07 test task", "T07 status transition test", now.plusDays(3));

    task.publish(now);

    assignment = TaskAssignment.create(1L, 10L, 101L, 2L, 1L, now);

    ReflectionTestUtils.setField(assignment, "version", 3L);

    lenient()
        .when(assignmentRepository.findForUpdate(1L, 100L))
        .thenReturn(Optional.of(assignment));

    lenient().when(taskRepository.findByTenantIdAndId(1L, 10L)).thenReturn(Optional.of(task));
  }

  @Test
  @DisplayName("Staff can submit assigned task")
  void staffCanSubmit() {
    AssignmentActor actor =
        new AssignmentActor(2L, 1L, 2L, TaskRole.STAFF, Set.of(), Set.of(101L), Set.of(101L));

    service.transition(
        actor, 100L, TaskAssignmentStatus.ASSIGNED, TaskAssignmentStatus.IN_REVIEW, 3L);

    assertThat(assignment.getStatus()).isEqualTo(TaskAssignmentStatus.IN_REVIEW);

    verify(membershipAccess).requireBranch(2L, 1L, 101L, BranchAction.EXECUTE_TASK);
  }

  @Test
  @DisplayName("Another staff cannot submit the assignment")
  void anotherStaffCannotSubmit() {
    AssignmentActor actor =
        new AssignmentActor(3L, 1L, 3L, TaskRole.STAFF, Set.of(), Set.of(101L), Set.of(101L));

    assertThatThrownBy(
            () ->
                service.transition(
                    actor, 100L, TaskAssignmentStatus.ASSIGNED, TaskAssignmentStatus.IN_REVIEW, 3L))
        .isInstanceOf(RuntimeException.class);

    assertThat(assignment.getStatus()).isEqualTo(TaskAssignmentStatus.ASSIGNED);
  }

  @Test
  @DisplayName("Branch manager can approve assignment")
  void managerCanApprove() {
    assignment.changeStatus(TaskAssignmentStatus.IN_REVIEW);

    AssignmentActor actor =
        new AssignmentActor(
            4L, 1L, 4L, TaskRole.BRANCH_MANAGER, Set.of(101L), Set.of(), Set.of(101L));

    service.transition(
        actor, 100L, TaskAssignmentStatus.IN_REVIEW, TaskAssignmentStatus.APPROVED, 3L);

    assertThat(assignment.getStatus()).isEqualTo(TaskAssignmentStatus.APPROVED);

    verify(membershipAccess).requireBranch(4L, 1L, 101L, BranchAction.REVIEW_TASK);
  }

  @Test
  @DisplayName("HQ admin can approve assignment")
  void hqAdminCanApprove() {
    assignment.changeStatus(TaskAssignmentStatus.IN_REVIEW);

    AssignmentActor actor =
        new AssignmentActor(1L, 1L, 1L, TaskRole.HQ_ADMIN, Set.of(), Set.of(), Set.of());

    service.transition(
        actor, 100L, TaskAssignmentStatus.IN_REVIEW, TaskAssignmentStatus.APPROVED, 3L);

    assertThat(assignment.getStatus()).isEqualTo(TaskAssignmentStatus.APPROVED);

    verify(membershipAccess).requireBranch(1L, 1L, 101L, BranchAction.REVIEW_TASK);
  }

  @Test
  @DisplayName("Rejects version conflict")
  void rejectsVersionConflict() {
    AssignmentActor actor =
        new AssignmentActor(2L, 1L, 2L, TaskRole.STAFF, Set.of(), Set.of(101L), Set.of(101L));

    assertThatThrownBy(
            () ->
                service.transition(
                    actor, 100L, TaskAssignmentStatus.ASSIGNED, TaskAssignmentStatus.IN_REVIEW, 2L))
        .isInstanceOf(RuntimeException.class);

    assertThat(assignment.getStatus()).isEqualTo(TaskAssignmentStatus.ASSIGNED);
  }

  @Test
  @DisplayName("Rejects invalid transition")
  void rejectsInvalidTransition() {
    AssignmentActor actor =
        new AssignmentActor(2L, 1L, 2L, TaskRole.STAFF, Set.of(), Set.of(101L), Set.of(101L));

    assertThatThrownBy(
            () ->
                service.transition(
                    actor, 100L, TaskAssignmentStatus.ASSIGNED, TaskAssignmentStatus.APPROVED, 3L))
        .isInstanceOf(RuntimeException.class);

    assertThat(assignment.getStatus()).isEqualTo(TaskAssignmentStatus.ASSIGNED);
  }
}
