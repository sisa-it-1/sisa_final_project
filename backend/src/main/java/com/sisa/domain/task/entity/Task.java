package com.sisa.domain.task.entity;

import com.sisa.global.common.entity.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.LocalDateTime;
import lombok.Getter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Getter
@Entity
@Table(name = "tasks")
public class Task extends BaseTimeEntity {

  protected Task() {}

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "tenant_id", nullable = false)
  private Long tenantId;

  @Column(name = "created_by", nullable = false)
  private Long createdBy;

  @Column(name = "title", nullable = false, length = 200)
  private String title;

  @Column(name = "content", columnDefinition = "TEXT")
  private String content;

  @Column(name = "due_at")
  private LocalDateTime dueAt;

  @Enumerated(EnumType.STRING)
  @JdbcTypeCode(SqlTypes.VARCHAR)
  @Column(name = "status", nullable = false, length = 20)
  private TaskStatus status;

  @Column(name = "published_at")
  private LocalDateTime publishedAt;

  @Column(name = "cancelled_at")
  private LocalDateTime cancelledAt;

  @Version
  @Column(name = "version", nullable = false)
  private Long version;

  public static Task create(
      Long tenantId, Long createdBy, String title, String content, LocalDateTime dueAt) {
    return new Task(tenantId, createdBy, title, content, dueAt);
  }

  private Task(Long tenantId, Long createdBy, String title, String content, LocalDateTime dueAt) {
    if (tenantId == null || createdBy == null) {
      throw new IllegalArgumentException("Tenant id and creator id are required.");
    }

    this.tenantId = tenantId;
    this.createdBy = createdBy;
    this.status = TaskStatus.DRAFT;
    this.dueAt = dueAt;

    update(title, content, dueAt);
  }

  public void update(String title, String content, LocalDateTime dueAt) {
    if (title == null || title.isBlank()) {
      throw new IllegalArgumentException("Task title cannot be empty.");
    }

    String normalizedTitle = title.strip();

    if (normalizedTitle.codePointCount(0, normalizedTitle.length()) > 200) {
      throw new IllegalArgumentException("Task title cannot exceed 200 characters.");
    }

    if (dueAt == null || !dueAt.isAfter(LocalDateTime.now())) {
      throw new IllegalArgumentException("Task due date must be in the future.");
    }

    if (this.status != TaskStatus.DRAFT) {
      throw new IllegalStateException("Only draft tasks can be updated.");
    }

    this.title = normalizedTitle;
    this.content = content;
    this.dueAt = dueAt;
  }

  public void publish(LocalDateTime publishedAt) {
    if (this.status != TaskStatus.DRAFT) {
      throw new IllegalStateException("Only draft tasks can be published.");
    }

    if (publishedAt == null) {
      throw new IllegalArgumentException("Published time is required.");
    }

    this.status = TaskStatus.PUBLISHED;
    this.publishedAt = publishedAt;
  }

  public void cancel(LocalDateTime cancelledAt) {
    if (this.status == TaskStatus.CANCELLED) {
      throw new IllegalStateException("Task is already cancelled.");
    }

    if (cancelledAt == null) {
      throw new IllegalArgumentException("Cancelled time is required.");
    }

    this.status = TaskStatus.CANCELLED;
    this.cancelledAt = cancelledAt;
  }
}
