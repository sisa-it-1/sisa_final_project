package com.sisa.domain.task.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TaskTest {

  @Test
  @DisplayName("작업을 생성하면 기본 상태는 DRAFT다")
  void createTask() {
    Task task = Task.create(1L, 10L, "테스트 작업", "작업 내용", LocalDateTime.now().plusDays(1));

    assertThat(task.getTenantId()).isEqualTo(1L);
    assertThat(task.getCreatedBy()).isEqualTo(10L);
    assertThat(task.getTitle()).isEqualTo("테스트 작업");
    assertThat(task.getStatus()).isEqualTo(TaskStatus.DRAFT);
  }

  @Test
  @DisplayName("테넌트 ID가 없으면 생성할 수 없다")
  void createWithoutTenantId() {
    assertThatThrownBy(() -> Task.create(null, 10L, "테스트 작업", "내용", null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("제목이 비어 있으면 생성할 수 없다")
  void createWithBlankTitle() {
    assertThatThrownBy(() -> Task.create(1L, 10L, " ", "내용", null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("초안 상태에서 작업 내용을 수정할 수 있다")
  void updateDraftTask() {
    LocalDateTime dueAt = LocalDateTime.now().plusDays(1);
    Task task = Task.create(1L, 10L, "기존 제목", "기존 내용", dueAt);

    LocalDateTime newDueAt = LocalDateTime.now().plusDays(2);
    task.update("변경 제목", "변경 내용", newDueAt);

    assertThat(task.getTitle()).isEqualTo("변경 제목");
    assertThat(task.getContent()).isEqualTo("변경 내용");
    assertThat(task.getDueAt()).isEqualTo(newDueAt);
  }

  @Test
  @DisplayName("작업을 게시하면 상태가 PUBLISHED로 변경된다")
  void publishTask() {
    Task task = Task.create(1L, 10L, "작업 제목", "작업 내용", LocalDateTime.now().plusDays(1));

    task.publish(LocalDateTime.now());

    assertThat(task.getStatus()).isEqualTo(TaskStatus.PUBLISHED);
    assertThat(task.getPublishedAt()).isNotNull();
  }

  @Test
  @DisplayName("작업을 취소하면 상태가 CANCELLED로 변경된다")
  void cancelTask() {
    Task task = Task.create(1L, 10L, "테스트 작업", "내용", LocalDateTime.now().plusDays(1));

    task.cancel(LocalDateTime.now());

    assertThat(task.getStatus()).isEqualTo(TaskStatus.CANCELLED);
    assertThat(task.getCancelledAt()).isNotNull();
  }

  @Test
  @DisplayName("이미 취소된 작업은 다시 취소할 수 없다")
  void cancelAlreadyCancelledTask() {
    Task task = Task.create(1L, 10L, "테스트 작업", "내용", LocalDateTime.now().plusDays(1));
    task.cancel(LocalDateTime.now());

    assertThatThrownBy(() -> task.cancel(LocalDateTime.now()))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  @DisplayName("수정할 제목이 비어 있으면 예외가 발생한다")
  void updateWithBlankTitle() {
    Task task = Task.create(1L, 10L, "기존 제목", "기존 내용", LocalDateTime.now().plusDays(1));

    assertThatThrownBy(() -> task.update(" ", "변경 내용", LocalDateTime.now().plusDays(2)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("수정할 마감일이 과거이면 예외가 발생한다")
  void updateWithPastDueAt() {
    Task task = Task.create(1L, 10L, "기존 제목", "기존 내용", LocalDateTime.now().plusDays(1));

    assertThatThrownBy(() -> task.update("변경 제목", "변경 내용", LocalDateTime.now().minusDays(1)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("게시된 작업은 수정할 수 없다")
  void updatePublishedTask() {
    Task task = Task.create(1L, 10L, "기존 제목", "기존 내용", LocalDateTime.now().plusDays(1));
    task.publish(LocalDateTime.now());

    assertThatThrownBy(() -> task.update("변경 제목", "변경 내용", LocalDateTime.now().plusDays(2)))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  @DisplayName("제목이 200자를 초과하면 수정할 수 없다")
  void updateWithTooLongTitle() {
    Task task = Task.create(1L, 10L, "기존 제목", "기존 내용", LocalDateTime.now().plusDays(1));
    String longTitle = "가".repeat(201);

    assertThatThrownBy(() -> task.update(longTitle, "변경 내용", LocalDateTime.now().plusDays(2)))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
