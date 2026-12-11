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
import java.time.LocalDateTime;
import java.util.Objects;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 업무 보고서에 사용되는 첨부파일 정보를 관리하는 엔티티. */
@Getter
@Entity
@Table(name = "report_attachments")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ReportAttachment extends BaseTimeEntity {

  // 첨부파일 고유 ID
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  // 첨부파일이 소속된 회사 ID
  @Column(name = "tenant_id", nullable = false)
  private Long tenantId;

  // 첨부파일이 연결될 업무 배정 ID
  @Column(name = "assignment_id", nullable = false)
  private Long assignmentId;

  // 연결된 보고서 ID (임시 저장 상태에서는 null)
  @Column(name = "report_id")
  private Long reportId;

  // 첨부파일을 업로드한 사용자 ID
  @Column(name = "uploaded_by", nullable = false)
  private Long uploadedBy;

  // 서버에서 생성한 파일 저장 키
  @Column(name = "storage_key", nullable = false, length = 512)
  private String storageKey;

  // 사용자가 업로드한 원본 파일명
  @Column(name = "original_name", nullable = false, length = 255)
  private String originalName;

  // 파일의 MIME 타입 (예: image/jpeg)
  @Column(name = "content_type", nullable = false, length = 100)
  private String contentType;

  // 파일 크기 (바이트 단위)
  @Column(name = "size_bytes", nullable = false)
  private long sizeBytes;

  // 첨부파일의 현재 상태
  @Enumerated(EnumType.STRING)
  @JdbcTypeCode(SqlTypes.VARCHAR)
  @Column(name = "status", nullable = false, length = 20)
  private ReportAttachmentStatus status;

  // 임시 첨부파일의 만료 시간 (UTC)
  @Column(name = "expires_at")
  private LocalDateTime expiresAt;

  /** 임시 첨부파일 생성에 필요한 초기 정보를 설정한다. */
  private ReportAttachment(
      Long tenantId,
      Long assignmentId,
      Long uploadedBy,
      String storageKey,
      String originalName,
      String contentType,
      long sizeBytes,
      LocalDateTime expiresAt) {

    // 크기가 0 이하인 파일은 등록할 수 없다.
    if (sizeBytes <= 0) {
      throw new IllegalArgumentException("File size must be greater than zero.");
    }

    this.tenantId = Objects.requireNonNull(tenantId);
    this.assignmentId = Objects.requireNonNull(assignmentId);
    this.uploadedBy = Objects.requireNonNull(uploadedBy);
    this.storageKey = Objects.requireNonNull(storageKey);
    this.originalName = Objects.requireNonNull(originalName);
    this.contentType = Objects.requireNonNull(contentType);
    this.sizeBytes = sizeBytes;
    this.expiresAt = Objects.requireNonNull(expiresAt);

    // 최초 업로드 시 임시 저장 상태로 설정한다.
    this.status = ReportAttachmentStatus.STAGED;

    // 아직 보고서에 연결되지 않은 상태이다.
    this.reportId = null;
  }

  /** 새로운 임시 첨부파일을 생성한다. */
  public static ReportAttachment createStaged(
      Long tenantId,
      Long assignmentId,
      Long uploadedBy,
      String storageKey,
      String originalName,
      String contentType,
      long sizeBytes,
      LocalDateTime expiresAt) {

    return new ReportAttachment(
        tenantId,
        assignmentId,
        uploadedBy,
        storageKey,
        originalName,
        contentType,
        sizeBytes,
        expiresAt);
  }

  /** 임시 첨부파일을 제출된 보고서에 연결한다. */
  public void attachTo(Report report, LocalDateTime now) {

    Objects.requireNonNull(report);
    Objects.requireNonNull(now);

    // 이미 연결된 첨부파일은 다시 연결할 수 없다.
    if (!isStaged()) {
      throw new IllegalStateException("Only staged attachments can be attached.");
    }

    // 만료된 첨부파일은 연결할 수 없다.
    if (isExpired(now)) {
      throw new IllegalStateException("Expired attachments cannot be attached.");
    }

    // 다른 회사의 보고서에 연결하는 것을 방지한다.
    if (!tenantId.equals(report.getTenantId())) {
      throw new IllegalArgumentException("Tenant ID does not match.");
    }

    // 다른 업무에 대한 보고서에 연결하는 것을 방지한다.
    if (!assignmentId.equals(report.getAssignmentId())) {
      throw new IllegalArgumentException("Assignment ID does not match.");
    }

    // DB에 저장되어 ID가 발급된 보고서에만 연결한다.
    this.reportId = Objects.requireNonNull(report.getId());

    // 연결 완료 상태로 변경한다.
    this.status = ReportAttachmentStatus.ATTACHED;

    // 연결된 첨부파일은 임시 파일 만료 대상에서 제외한다.
    this.expiresAt = null;
  }

  /** 현재 첨부파일이 임시 저장 상태인지 확인한다. */
  public boolean isStaged() {
    return status == ReportAttachmentStatus.STAGED;
  }

  /** 현재 첨부파일이 보고서에 연결된 상태인지 확인한다. */
  public boolean isAttached() {
    return status == ReportAttachmentStatus.ATTACHED;
  }

  /** 임시 첨부파일의 유효기간이 지났는지 확인한다. */
  public boolean isExpired(LocalDateTime now) {

    Objects.requireNonNull(now);

    return isStaged() && expiresAt != null && !expiresAt.isAfter(now);
  }
}
