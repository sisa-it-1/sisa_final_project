package com.sisa.domain.dashboard.repository;

import com.sisa.domain.dashboard.dto.DashboardBranchCount;
import com.sisa.domain.task.entity.TaskAssignment;
import java.util.Set;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** Read-only aggregate query for the dashboard. Assignment writes stay in the task domain. */
public interface DashboardRepository extends Repository<TaskAssignment, Long> {

  @Query(
      """
      SELECT new com.sisa.domain.dashboard.dto.DashboardBranchCount(
          b.id,
          b.name,
          COUNT(a),
          SUM(CASE WHEN a.status =
              com.sisa.domain.task.entity.TaskAssignmentStatus.ASSIGNED
              THEN 1L ELSE 0L END),
          SUM(CASE WHEN a.status =
              com.sisa.domain.task.entity.TaskAssignmentStatus.IN_REVIEW
              THEN 1L ELSE 0L END),
          SUM(CASE WHEN a.status =
              com.sisa.domain.task.entity.TaskAssignmentStatus.APPROVED
              THEN 1L ELSE 0L END),
          SUM(CASE WHEN a.status =
              com.sisa.domain.task.entity.TaskAssignmentStatus.REJECTED
              THEN 1L ELSE 0L END),
          SUM(CASE WHEN a.status =
              com.sisa.domain.task.entity.TaskAssignmentStatus.CANCELLED
              THEN 1L ELSE 0L END)
      )
      FROM TaskAssignment a
      JOIN Branch b
        ON b.id = a.branchId
       AND b.tenantId = a.tenantId
      JOIN Task t
        ON t.id = a.taskId
       AND t.tenantId = a.tenantId
      WHERE a.tenantId = :tenantId
        AND b.status =
            com.sisa.domain.organization.entity.OrganizationStatus.ACTIVE
        AND (
          :isHqAdmin = true
          OR (:isManager = true AND a.branchId IN :managedBranchIds)
          OR (
            :isStaff = true
            AND a.branchId IN :staffBranchIds
            AND (
              a.tenantMembershipId = :membershipId
              OR a.tenantMembershipId IS NULL
            )
          )
        )
      GROUP BY b.id, b.name
      ORDER BY b.id
      """)
  java.util.List<DashboardBranchCount> findBranchCounts(
      @Param("tenantId") Long tenantId,
      @Param("isHqAdmin") boolean isHqAdmin,
      @Param("isManager") boolean isManager,
      @Param("isStaff") boolean isStaff,
      @Param("managedBranchIds") Set<Long> managedBranchIds,
      @Param("staffBranchIds") Set<Long> staffBranchIds,
      @Param("membershipId") Long membershipId);
}
