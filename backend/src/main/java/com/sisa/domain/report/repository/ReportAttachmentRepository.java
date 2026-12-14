package com.sisa.domain.report.repository;

import com.sisa.domain.report.entity.ReportAttachment;
import com.sisa.domain.report.entity.ReportAttachmentStatus;
import jakarta.persistence.LockModeType;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 업무 보고서 첨부파일의 저장 및 조회를 담당하는 Repository. */
public interface ReportAttachmentRepository extends JpaRepository<ReportAttachment, Long> {

  // 회사 ID와 첨부파일 ID를 기준으로 특정 첨부파일을 조회한다.
  Optional<ReportAttachment> findByTenantIdAndId(Long tenantId, Long id);

  // 첨부파일을 조회하면서 쓰기 잠금을 획득한다.
  // 동일한 첨부파일의 중복 연결 및 동시 삭제를 방지하기 위해 사용한다.
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  Optional<ReportAttachment> findForUpdateByTenantIdAndId(Long tenantId, Long id);

  // 특정 보고서에 연결된 전체 첨부파일을 조회한다.
  List<ReportAttachment> findAllByTenantIdAndAssignmentIdAndReportIdOrderByIdAsc(
      Long tenantId, Long assignmentId, Long reportId);

  // 특정 사용자가 특정 업무에 임시 업로드한 첨부파일을 조회한다.
  List<ReportAttachment> findAllByTenantIdAndAssignmentIdAndUploadedByAndStatus(
      Long tenantId, Long assignmentId, Long uploadedBy, ReportAttachmentStatus status);

  // 유효기간이 지난 임시 첨부파일을 조회한다.
  List<ReportAttachment> findAllByStatusAndExpiresAtLessThanEqual(
      ReportAttachmentStatus status, LocalDateTime now);

  // 특정 저장 키가 이미 등록되어 있는지 확인한다.
  boolean existsByStorageKey(String storageKey);

  /** 첨부파일이 소속된 업무 배정 ID를 조회한다. */
  @Query(
      """
    select a.assignmentId
    from ReportAttachment a
    where a.tenantId = :tenantId
      and a.id = :attachmentId
    """)
  Optional<Long> findAssignmentId(
      @Param("tenantId") Long tenantId, @Param("attachmentId") Long attachmentId);

  /** 만료된 임시 첨부파일의 정리 대상 정보를 조회한다. */
  @Query(
      """
    select a.id as id,
           a.tenantId as tenantId,
           a.assignmentId as assignmentId
    from ReportAttachment a
    where a.status = :status
      and a.expiresAt <= :now
      and a.reportId is null
    order by a.expiresAt asc, a.id asc
    """)
  List<CleanupCandidate> findExpiredCandidates(
      @Param("status") ReportAttachmentStatus status,
      @Param("now") LocalDateTime now,
      Pageable pageable);

  /** 만료 파일 정리에 필요한 최소한의 정보만 조회한다. */
  interface CleanupCandidate {

    Long getId();

    Long getTenantId();

    Long getAssignmentId();
  }
}
