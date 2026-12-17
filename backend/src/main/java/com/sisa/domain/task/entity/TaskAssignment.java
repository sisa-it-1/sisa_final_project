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
@Table(name = "task_assignments")
public class TaskAssignment extends BaseTimeEntity {

  protected TaskAssignment() {}

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "tenant_id", nullable = false)
  private Long tenantId;

  @Column(name = "task_id", nullable = false)
  private Long taskId;

  @Column(name = "branch_id", nullable = false)
  private Long branchId;

  @Column(name = "tenant_membership_id")
  private Long tenantMembershipId;

  @Column(name = "assigned_by", nullable = false)
  private Long assignedBy;

  @Enumerated(EnumType.STRING)
  @JdbcTypeCode(SqlTypes.VARCHAR)
  @Column(name = "status", nullable = false, length = 24)
  private TaskAssignmentStatus status;

  @Column(name = "assigned_at", nullable = false)
  private LocalDateTime assignedAt;

  @Version
  @Column(name = "version", nullable = false)
  private Long version;

  public static TaskAssignment create(
      Long tenantId,
      Long taskId,
      Long branchId,
      Long tenantMembershipId,
      Long assignedBy,
      LocalDateTime assignedAt) {
    return new TaskAssignment(
        tenantId, taskId, branchId, tenantMembershipId, assignedBy, assignedAt);
  }

  private TaskAssignment(
      Long tenantId,
      Long taskId,
      Long branchId,
      Long tenantMembershipId,
      Long assignedBy,
      LocalDateTime assignedAt) {
    if (tenantId == null || taskId == null || branchId == null || assignedBy == null) {
      throw new IllegalArgumentException("Required assignment information is missing.");
    }

    if (assignedAt == null) {
      throw new IllegalArgumentException("Assigned time is required.");
    }

    this.tenantId = tenantId;
    this.taskId = taskId;
    this.branchId = branchId;
    this.tenantMembershipId = tenantMembershipId;
    this.assignedBy = assignedBy;
    this.assignedAt = assignedAt;
    this.status = TaskAssignmentStatus.ASSIGNED;
  }

  public void changeStatus(TaskAssignmentStatus status) {
    if (status == null) {
      throw new IllegalArgumentException("Assignment status cannot be null.");
    }

    this.status = status;
  }

  public void changeAssignee(Long tenantMembershipId) {
    this.tenantMembershipId = tenantMembershipId;
  }
}
