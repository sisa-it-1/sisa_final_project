package com.sisa.domain.task.repository;

import com.sisa.domain.task.entity.Task;
import com.sisa.domain.task.entity.TaskStatus;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TaskRepository extends JpaRepository<Task, Long> {

  Optional<Task> findByTenantIdAndId(Long tenantId, Long id);

  Page<Task> findAllByTenantIdOrderByCreatedAtDescIdDesc(Long tenantId, Pageable pageable);

  Page<Task> findAllByTenantIdAndStatusOrderByCreatedAtDescIdDesc(
      Long tenantId, TaskStatus status, Pageable pageable);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("SELECT t FROM Task t WHERE t.tenantId = :tenantId AND t.id = :taskId")
  Optional<Task> findForUpdate(@Param("tenantId") Long tenantId, @Param("taskId") Long taskId);
}
