package com.sisa.domain.report.entity;

import com.sisa.global.common.entity.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.LocalDateTime;
import java.util.Objects;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 업무 수행 보고서 정보를 관리하는 엔티티. */
@Getter
@Entity
@Table(name = "reports")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Report extends BaseTimeEntity {

  // 보고서 고유 ID
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  // 보고서가 소속된 회사 ID
  @Column(name = "tenant_id", nullable = false)
  private Long tenantId;

  // 보고 대상 업무 배정 ID
  @Column(name = "assignment_id", nullable = false)
  private Long assignmentId;

  // 보고서 제출 회차 (최초 1회, 재제출 시 증가)
  @Column(name = "revision_no", nullable = false)
  private int revisionNo;

  // 보고서를 제출한 사용자 ID
  @Column(name = "submitted_by", nullable = false)
  private Long submittedBy;

  // 업무 수행 결과 및 메모
  @Column(name = "memo", nullable = false, columnDefinition = "TEXT")
  private String memo;

  // 보고서 처리 상태
  @Enumerated(EnumType.STRING)
  @JdbcTypeCode(SqlTypes.VARCHAR)
  @Column(name = "status", nullable = false, length = 20)
  private ReportStatus status;

  // 보고서 제출 시간 (UTC)
  @Column(name = "submitted_at", nullable = false)
  private LocalDateTime submittedAt;

  // 보고서를 승인 또는 반려한 사용자 ID
  @Column(name = "reviewed_by")
  private Long reviewedBy;

  // 보고서 승인 또는 반려 처리 시간 (UTC)
  @Column(name = "reviewed_at")
  private LocalDateTime reviewedAt;

  // 보고서 반려 사유
  @Column(name = "rejection_reason", length = 1000)
  private String rejectionReason;

  // 동시 수정 충돌을 방지하기 위한 낙관적 잠금 버전
  @Version
  @Column(name = "version", nullable = false)
  private Long version;

  /** 보고서 생성에 필요한 초기 데이터를 설정한다. */
  private Report(
      Long tenantId,
      Long assignmentId,
      int revisionNo,
      Long submittedBy,
      String memo,
      LocalDateTime submittedAt) {

    // 제출 회차는 반드시 1 이상이어야 한다.
    if (revisionNo < 1) {
      throw new IllegalArgumentException("Revision number must be greater than zero.");
    }

    this.tenantId = Objects.requireNonNull(tenantId);
    this.assignmentId = Objects.requireNonNull(assignmentId);
    this.revisionNo = revisionNo;
    this.submittedBy = Objects.requireNonNull(submittedBy);
    this.memo = Objects.requireNonNull(memo);
    this.submittedAt = Objects.requireNonNull(submittedAt);

    // 최초 생성 시 검토 대기 상태로 설정한다.
    this.status = ReportStatus.SUBMITTED;
  }

  /** 새로운 업무 보고서를 생성한다. */
  public static Report create(
      Long tenantId,
      Long assignmentId,
      int revisionNo,
      Long submittedBy,
      String memo,
      LocalDateTime submittedAt) {

    return new Report(tenantId, assignmentId, revisionNo, submittedBy, memo, submittedAt);
  }

  /** 제출된 보고서를 승인한다. */
  public void approve(Long reviewerId, LocalDateTime reviewedAt) {

    validateSubmitted();

    Objects.requireNonNull(reviewerId);
    Objects.requireNonNull(reviewedAt);

    this.reviewedBy = reviewerId;
    this.reviewedAt = reviewedAt;
    this.rejectionReason = null;
    this.status = ReportStatus.APPROVED;
  }

  /** 제출된 보고서를 반려한다. */
  public void reject(Long reviewerId, LocalDateTime reviewedAt, String rejectionReason) {

    validateSubmitted();

    Objects.requireNonNull(reviewerId);
    Objects.requireNonNull(reviewedAt);

    // 반려 사유는 반드시 입력해야 한다.
    String reason = Objects.requireNonNull(rejectionReason).strip();

    if (reason.isEmpty()) {
      throw new IllegalArgumentException("Rejection reason must not be empty.");
    }

    // 반려 사유는 최대 1000자로 제한한다.
    if (reason.codePointCount(0, reason.length()) > 1000) {
      throw new IllegalArgumentException("Rejection reason must not exceed 1000 characters.");
    }

    this.reviewedBy = reviewerId;
    this.reviewedAt = reviewedAt;
    this.rejectionReason = reason;
    this.status = ReportStatus.REJECTED;
  }

  /** 현재 보고서가 검토 대기 상태인지 확인한다. */
  public boolean isSubmitted() {
    return status == ReportStatus.SUBMITTED;
  }

  /** 이미 처리된 보고서의 중복 승인 및 반려를 방지한다. */
  private void validateSubmitted() {
    if (!isSubmitted()) {
      throw new IllegalStateException("Only submitted reports can be reviewed.");
    }
  }
}
