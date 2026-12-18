package com.sisa.domain.organization.repository;

import com.sisa.domain.organization.entity.Invitation;
import com.sisa.domain.organization.entity.InvitationStatus;
import jakarta.persistence.LockModeType;
import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface InvitationRepository extends JpaRepository<Invitation, Long> {
  @Query("SELECT i.tenantId FROM Invitation i WHERE i.tokenHash = :tokenHash")
  Optional<Long> findTenantIdByTokenHash(@Param("tokenHash") String tokenHash);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("SELECT i FROM Invitation i WHERE i.tokenHash = :tokenHash")
  Optional<Invitation> findByTokenHashForUpdate(@Param("tokenHash") String tokenHash);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("SELECT i FROM Invitation i WHERE i.tenantId = :tenantId AND i.id = :id")
  Optional<Invitation> findByTenantIdAndIdForUpdate(
      @Param("tenantId") Long tenantId, @Param("id") Long id);

  boolean existsByTenantIdAndEmailAndStatusAndExpiresAtAfter(
      Long tenantId, String email, InvitationStatus status, LocalDateTime now);

  Page<Invitation> findByTenantIdAndStatus(
      Long tenantId, InvitationStatus status, Pageable pageable);

  @Query(
      """
      SELECT i
      FROM Invitation i
      WHERE i.tenantId = :tenantId
        AND (:branchId IS NULL OR i.branchId = :branchId)
        AND (:status IS NULL OR i.status = :status)
      """)
  Page<Invitation> findInvitationsForHqAdmin(
      @Param("tenantId") Long tenantId,
      @Param("branchId") Long branchId,
      @Param("status") InvitationStatus status,
      Pageable pageable);

  @Query(
      """
      SELECT i
      FROM Invitation i
      WHERE i.tenantId = :tenantId
        AND (:branchId IS NULL OR i.branchId = :branchId)
        AND (:status IS NULL OR i.status = :status)
        AND EXISTS (
          SELECT m.id
          FROM BranchMembership m, Branch b
          WHERE m.tenantId = i.tenantId
            AND m.branchId = i.branchId
            AND m.tenantMembershipId = :membershipId
            AND m.status = com.sisa.domain.organization.entity.MembershipStatus.ACTIVE
            AND m.role = com.sisa.domain.organization.entity.BranchRole.MANAGER
            AND b.tenantId = m.tenantId
            AND b.id = m.branchId
            AND b.status = com.sisa.domain.organization.entity.OrganizationStatus.ACTIVE
        )
      """)
  Page<Invitation> findInvitationsForManager(
      @Param("tenantId") Long tenantId,
      @Param("membershipId") Long membershipId,
      @Param("branchId") Long branchId,
      @Param("status") InvitationStatus status,
      Pageable pageable);
}
