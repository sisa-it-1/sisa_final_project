package com.sisa.domain.organization.repository;

import com.sisa.domain.organization.entity.Branch;
import com.sisa.domain.organization.entity.OrganizationStatus;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BranchRepository extends JpaRepository<Branch, Long> {

  Optional<Branch> findByTenantIdAndId(Long tenantId, Long id);

  boolean existsByTenantIdAndName(Long tenantId, String name);

  Page<Branch> findByTenantIdAndStatus(Long tenantId, OrganizationStatus status, Pageable pageable);

  Optional<Branch> findByTenantIdAndIdAndStatus(Long tenantId, Long id, OrganizationStatus status);
}
