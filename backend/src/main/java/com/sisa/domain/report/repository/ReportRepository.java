package com.sisa.domain.report.repository;

import com.sisa.domain.report.entity.Report;
import com.sisa.domain.report.entity.ReportStatus;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** 업무 보고서의 저장 및 조회를 담당하는 Repository. */
public interface ReportRepository extends JpaRepository<Report, Long> {

  // 회사 ID와 보고서 ID를 기준으로 특정 보고서를 조회한다.
  Optional<Report> findByTenantIdAndId(Long tenantId, Long id);

  // 특정 업무에 대한 가장 최근 회차의 보고서를 조회한다.
  Optional<Report> findFirstByTenantIdAndAssignmentIdOrderByRevisionNoDesc(
      Long tenantId, Long assignmentId);

  // 특정 업무의 전체 보고 이력을 최신 회차순으로 조회한다.
  List<Report> findAllByTenantIdAndAssignmentIdOrderByRevisionNoDesc(
      Long tenantId, Long assignmentId);

  // 특정 업무에 검토 대기 등의 지정된 상태인 보고서가 존재하는지 확인한다.
  boolean existsByTenantIdAndAssignmentIdAndStatus(
      Long tenantId, Long assignmentId, ReportStatus status);
}
