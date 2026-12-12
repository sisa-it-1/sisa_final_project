package com.sisa.domain.organization.repository;

import com.sisa.domain.organization.entity.OrganizationStatus;
import com.sisa.domain.organization.entity.Tenant;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TenantRepository extends JpaRepository<Tenant, Long> {

  Optional<Tenant> findByIdAndStatus(Long id, OrganizationStatus status);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("SELECT t from Tenant t WHERE t.id = :id")
  Optional<Tenant> findForUpdate(@Param("id") Long id);
}
