package com.sisa.domain.task.repository;

import com.sisa.domain.task.entity.TaskAssignment;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TaskAssignmentRepository extends JpaRepository<TaskAssignment, Long> {

  Optional<TaskAssignment> findByTenantIdAndId(Long tenantId, Long id);
}
