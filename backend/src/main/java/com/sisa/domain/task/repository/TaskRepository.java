package com.sisa.domain.task.repository;

import com.sisa.domain.task.entity.Task;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TaskRepository extends JpaRepository<Task, Long> {

  Optional<Task> findByTenantIdAndId(Long tenantId, Long id);
}
