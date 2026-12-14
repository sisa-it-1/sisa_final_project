package com.sisa.domain.report.repository;

import com.sisa.domain.report.entity.Report;
import com.sisa.domain.report.entity.ReportStatus;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 업무 보고서의 저장 및 조회를 담당하는 Repository. */
public interface ReportRepository extends JpaRepository<Report, Long> {

  // 회사 ID와 보고서 ID를 기준으로 특정 보고서를 조회한다.
  Optional<Report> findByTenantIdAndId(Long tenantId, Long id);

  // 특정 업무에 대한 가장 최근 회차의 보고서를 조회한다.
  Optional<Report> findFirstByTenantIdAndAssignmentIdOrderByRevisionNoDesc(
      Long tenantId, Long assignmentId);

  // 최신 보고서를 조회하면서 쓰기 잠금을 획득한다.
  // 동시 제출 및 상태 변경 시 데이터 충돌을 방지한다.
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  Optional<Report> findFirstForUpdateByTenantIdAndAssignmentIdOrderByRevisionNoDesc(
      Long tenantId, Long assignmentId);

  // 특정 업무의 전체 보고 이력을 최신 회차순으로 조회한다.
  List<Report> findAllByTenantIdAndAssignmentIdOrderByRevisionNoDesc(
      Long tenantId, Long assignmentId);

  // 특정 업무에 지정된 상태의 보고서가 존재하는지 확인한다.
  boolean existsByTenantIdAndAssignmentIdAndStatus(
      Long tenantId, Long assignmentId, ReportStatus status);

  /** 보고서가 소속된 업무 배정 ID를 조회한다. */
  @Query(
      """
      select r.assignmentId
      from Report r
      where r.tenantId = :tenantId
        and r.id = :reportId
      """)
  Optional<Long> findAssignmentId(
      @Param("tenantId") Long tenantId, @Param("reportId") Long reportId);
}
