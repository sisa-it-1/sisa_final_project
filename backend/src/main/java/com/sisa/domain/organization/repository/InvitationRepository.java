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
}
