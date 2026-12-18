package com.sisa.domain.task.repository;

import com.sisa.domain.task.dto.AssignmentSummaryResponse;
import com.sisa.domain.task.entity.TaskAssignment;
import jakarta.persistence.LockModeType;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TaskAssignmentRepository extends JpaRepository<TaskAssignment, Long> {

  Optional<TaskAssignment> findByTenantIdAndId(Long tenantId, Long id);

  @Query(
      """
      SELECT a.taskId
      FROM TaskAssignment a
      WHERE a.tenantId = :tenantId
        AND a.id = :assignmentId
      """)
  Optional<Long> findTaskIdByTenantIdAndAssignmentId(
      @Param("tenantId") Long tenantId, @Param("assignmentId") Long assignmentId);

  List<TaskAssignment> findAllByTenantIdAndTaskIdOrderByIdAsc(Long tenantId, Long taskId);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query(
      """
      SELECT a
      FROM TaskAssignment a
      WHERE a.tenantId = :tenantId
        AND a.taskId = :taskId
      ORDER BY a.id ASC
      """)
  List<TaskAssignment> findAllForUpdate(
      @Param("tenantId") Long tenantId, @Param("taskId") Long taskId);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query(
      """
      SELECT a
      FROM TaskAssignment a
      WHERE a.tenantId = :tenantId
        AND a.id = :assignmentId
      """)
  Optional<TaskAssignment> findForUpdate(
      @Param("tenantId") Long tenantId, @Param("assignmentId") Long assignmentId);

  @Query(
      value =
          """
          SELECT new com.sisa.domain.task.dto.AssignmentSummaryResponse(
              a.id,
              a.taskId,
              a.branchId,
              t.title,
              a.status,
              t.dueAt,
              CASE
                WHEN t.dueAt IS NOT NULL
                  AND t.dueAt < :now
                  AND a.status NOT IN (
                    com.sisa.domain.task.entity.TaskAssignmentStatus.APPROVED,
                    com.sisa.domain.task.entity.TaskAssignmentStatus.CANCELLED
                  )
                THEN true
                ELSE false
              END
          )
          FROM TaskAssignment a
          JOIN Task t
            ON t.id = a.taskId
           AND t.tenantId = a.tenantId
          JOIN Branch b
            ON b.id = a.branchId
           AND b.tenantId = a.tenantId
          WHERE a.tenantId = :tenantId
            AND b.status = com.sisa.domain.organization.entity.OrganizationStatus.ACTIVE
            AND (
              :isHqAdmin = true
              OR (
                :isManager = true
                AND a.branchId IN :managedBranchIds
              )
              OR (
                :isStaff = true
                AND a.branchId IN :staffBranchIds
                AND (
                  a.tenantMembershipId = :tenantMembershipId
                  OR a.tenantMembershipId IS NULL
                )
              )
            )
            AND (:branchId IS NULL OR a.branchId = :branchId)
            AND (:status IS NULL OR a.status = :status)
            AND (:taskId IS NULL OR a.taskId = :taskId)
          ORDER BY
            CASE WHEN t.dueAt IS NULL THEN 1 ELSE 0 END ASC,
            t.dueAt ASC,
            a.id ASC
          """,
      countQuery =
          """
          SELECT COUNT(a)
          FROM TaskAssignment a
          JOIN Task t
            ON t.id = a.taskId
           AND t.tenantId = a.tenantId
          JOIN Branch b
            ON b.id = a.branchId
           AND b.tenantId = a.tenantId
          WHERE a.tenantId = :tenantId
            AND b.status = com.sisa.domain.organization.entity.OrganizationStatus.ACTIVE
            AND (
              :isHqAdmin = true
              OR (
                :isManager = true
                AND a.branchId IN :managedBranchIds
              )
              OR (
                :isStaff = true
                AND a.branchId IN :staffBranchIds
                AND (
                  a.tenantMembershipId = :tenantMembershipId
                  OR a.tenantMembershipId IS NULL
                )
              )
            )
            AND (:branchId IS NULL OR a.branchId = :branchId)
            AND (:status IS NULL OR a.status = :status)
            AND (:taskId IS NULL OR a.taskId = :taskId)
          """)
  Page<AssignmentSummaryResponse> findAssignmentSummaries(
      @Param("tenantId") Long tenantId,
      @Param("isHqAdmin") boolean isHqAdmin,
      @Param("isManager") boolean isManager,
      @Param("isStaff") boolean isStaff,
      @Param("managedBranchIds") Set<Long> managedBranchIds,
      @Param("staffBranchIds") Set<Long> staffBranchIds,
      @Param("tenantMembershipId") Long tenantMembershipId,
      @Param("branchId") Long branchId,
      @Param("status") com.sisa.domain.task.entity.TaskAssignmentStatus status,
      @Param("taskId") Long taskId,
      @Param("now") LocalDateTime now,
      Pageable pageable);
}
