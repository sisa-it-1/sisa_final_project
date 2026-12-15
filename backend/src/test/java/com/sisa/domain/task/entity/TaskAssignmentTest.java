package com.sisa.domain.task.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TaskAssignmentTest {

  @Test
  @DisplayName("할당을 생성하면 기본 상태는 ASSIGNED다")
  void createAssignment() {
    LocalDateTime assignedAt = LocalDateTime.now();

    TaskAssignment assignment = TaskAssignment.create(
      1L, 100L, 10L, 50L, 20L, assignedAt
    );

    assertThat(assignment.getTenantId()).isEqualTo(1L);
    assertThat(assignment.getTaskId()).isEqualTo(100L);
    assertThat(assignment.getBranchId()).isEqualTo(10L);
    assertThat(assignment.getTenantMembershipId()).isEqualTo(50L);
    assertThat(assignment.getAssignedBy()).isEqualTo(20L);
    assertThat(assignment.getAssignedAt()).isEqualTo(assignedAt);
    assertThat(assignment.getStatus()).isEqualTo(TaskAssignmentStatus.ASSIGNED);
  }

  @Test
  @DisplayName("담당자가 없어도 지점 전체 할당을 생성할 수 있다")
  void createBranchWideAssignment() {
    TaskAssignment assignment = TaskAssignment.create(
      1L, 100L, 10L, null, 20L, LocalDateTime.now()
    );

    assertThat(assignment.getTenantMembershipId()).isNull();
    assertThat(assignment.getStatus()).isEqualTo(TaskAssignmentStatus.ASSIGNED);
  }

  @Test
  @DisplayName("필수 정보가 없으면 할당을 생성할 수 없다")
  void createWithoutRequiredInformation() {
    assertThatThrownBy(() ->
      TaskAssignment.create(
        null, 100L, 10L, 50L, 20L, LocalDateTime.now()
      )
    ).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("할당 시간이 없으면 생성할 수 없다")
  void createWithoutAssignedAt() {
    assertThatThrownBy(() ->
      TaskAssignment.create(
        1L, 100L, 10L, 50L, 20L, null
      )
    ).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("할당 상태를 변경할 수 있다")
  void changeStatus() {
    TaskAssignment assignment = TaskAssignment.create(
      1L, 100L, 10L, 50L, 20L, LocalDateTime.now()
    );

    assignment.changeStatus(TaskAssignmentStatus.APPROVED);

    assertThat(assignment.getStatus()).isEqualTo(TaskAssignmentStatus.APPROVED);
  }

  @Test
  @DisplayName("상태 변경에 null을 전달하면 예외가 발생한다")
  void changeStatusToNull() {
    TaskAssignment assignment = TaskAssignment.create(
      1L, 100L, 10L, 50L, 20L, LocalDateTime.now()
    );

    assertThatThrownBy(() -> assignment.changeStatus(null))
      .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("담당자를 변경할 수 있다")
  void changeAssignee() {
    TaskAssignment assignment = TaskAssignment.create(
      1L, 100L, 10L, 50L, 20L, LocalDateTime.now()
    );

    assignment.changeAssignee(60L);

    assertThat(assignment.getTenantMembershipId()).isEqualTo(60L);
  }
}
