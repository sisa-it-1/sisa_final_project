package com.sisa.domain.report.dto.response;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.sisa.domain.report.entity.Report;
import com.sisa.domain.report.entity.ReportAttachment;
import com.sisa.domain.report.entity.ReportStatus;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

/** 업무 보고서 조회 응답 DTO 테스트 (RPT-API-05~07). */
class ReportQueryResponseTest {

  // 테스트에서 공통으로 사용할 제출 시각 (UTC)
  private static final LocalDateTime SUBMITTED_AT = LocalDateTime.of(2026, 12, 15, 0, 0);

  @Test
  @DisplayName("보고서 요약 응답의 ID와 제출 시각을 변환한다")
  void convertsReportSummary() {

    Report report = createReport();

    ReportSummary response = ReportSummary.from(report);

    // 숫자 ID가 문자열로 변환되는지 확인한다.
    assertThat(response.id()).isEqualTo("701");
    assertThat(response.assignmentId()).isEqualTo("301");
    assertThat(response.submittedBy()).isEqualTo("101");

    // 보고서 상태 및 제출 회차를 확인한다.
    assertThat(response.revisionNo()).isEqualTo(1);
    assertThat(response.status()).isEqualTo(ReportStatus.SUBMITTED);
    assertThat(response.version()).isEqualTo(0L);

    // 제출 시각이 UTC Instant로 변환되는지 확인한다.
    assertThat(response.submittedAt()).isEqualTo(Instant.parse("2026-12-15T00:00:00Z"));
  }

  @Test
  @DisplayName("첨부파일 응답에 사진 조회 URL을 생성한다")
  void convertsAttachmentResponse() {

    ReportAttachment attachment = createAttachment();

    ReportAttachmentResponse response = ReportAttachmentResponse.from(attachment);

    assertThat(response.id()).isEqualTo("801");
    assertThat(response.originalName()).isEqualTo("work_photo.jpg");
    assertThat(response.contentType()).isEqualTo("image/jpeg");
    assertThat(response.sizeBytes()).isEqualTo(102400L);

    // 실제 저장 경로 대신 조회 API 주소를 반환한다.
    assertThat(response.contentUrl()).isEqualTo("/api/attachments/801/content");
  }

  @Test
  @DisplayName("미검토 보고서의 상세 정보를 반환한다")
  void convertsSubmittedReportDetail() {

    Report report = createReport();
    ReportAttachment attachment = createAttachment();

    ReportDetailResponse response = ReportDetailResponse.from(report, List.of(attachment));

    assertThat(response.id()).isEqualTo("701");
    assertThat(response.memo()).isEqualTo("업무 수행 완료");
    assertThat(response.status()).isEqualTo(ReportStatus.SUBMITTED);

    // 아직 승인 또는 반려되지 않았으므로 null이어야 한다.
    assertThat(response.reviewedBy()).isNull();
    assertThat(response.reviewedAt()).isNull();
    assertThat(response.rejectionReason()).isNull();

    // 보고서에 연결된 첨부파일 정보를 확인한다.
    assertThat(response.attachments()).hasSize(1);
    assertThat(response.attachments().get(0).id()).isEqualTo("801");
  }

  @Test
  @DisplayName("반려된 보고서의 검토자와 반려 사유를 반환한다")
  void convertsRejectedReportDetail() {

    Report report = createReport();

    // 반려 상태인 보고서 데이터를 설정한다.
    when(report.getStatus()).thenReturn(ReportStatus.REJECTED);
    when(report.getReviewedBy()).thenReturn(201L);
    when(report.getReviewedAt()).thenReturn(SUBMITTED_AT.plusHours(1));
    when(report.getRejectionReason()).thenReturn("사진을 다시 첨부해 주세요.");
    when(report.getVersion()).thenReturn(1L);

    ReportDetailResponse response = ReportDetailResponse.from(report, List.of(createAttachment()));

    assertThat(response.status()).isEqualTo(ReportStatus.REJECTED);
    assertThat(response.reviewedBy()).isEqualTo("201");
    assertThat(response.reviewedAt()).isEqualTo(Instant.parse("2026-12-15T01:00:00Z"));
    assertThat(response.rejectionReason()).isEqualTo("사진을 다시 첨부해 주세요.");
    assertThat(response.version()).isEqualTo(1L);
  }

  @Test
  @DisplayName("보고서 목록의 페이지 정보를 반환한다")
  void convertsPageResponse() {

    ReportSummary summary = ReportSummary.from(createReport());

    // 전체 데이터 45개, 페이지당 20개인 상황을 가정한다.
    Page<ReportSummary> page = new PageImpl<>(List.of(summary), PageRequest.of(0, 20), 45);

    ReportPageResponse<ReportSummary> response = ReportPageResponse.from(page);

    assertThat(response.items()).hasSize(1);
    assertThat(response.page()).isZero();
    assertThat(response.size()).isEqualTo(20);
    assertThat(response.totalElements()).isEqualTo(45L);
    assertThat(response.totalPages()).isEqualTo(3);
  }

  @Test
  @DisplayName("조회 결과가 없는 경우 빈 페이지를 반환한다")
  void convertsEmptyPageResponse() {

    Page<ReportSummary> page = Page.empty(PageRequest.of(0, 20));

    ReportPageResponse<ReportSummary> response = ReportPageResponse.from(page);

    // 조회 결과가 없어도 정상적인 페이지 정보를 반환한다.
    assertThat(response.items()).isEmpty();
    assertThat(response.page()).isZero();
    assertThat(response.size()).isEqualTo(20);
    assertThat(response.totalElements()).isZero();
    assertThat(response.totalPages()).isZero();
  }

  /** 테스트에 사용할 가상의 보고서 엔티티를 생성한다. */
  private Report createReport() {

    Report report = mock(Report.class);

    when(report.getId()).thenReturn(701L);
    when(report.getAssignmentId()).thenReturn(301L);
    when(report.getRevisionNo()).thenReturn(1);
    when(report.getSubmittedBy()).thenReturn(101L);
    when(report.getMemo()).thenReturn("업무 수행 완료");
    when(report.getStatus()).thenReturn(ReportStatus.SUBMITTED);
    when(report.getSubmittedAt()).thenReturn(SUBMITTED_AT);
    when(report.getVersion()).thenReturn(0L);

    // 미검토 상태에서는 검토자, 검토 시각, 반려 사유가 존재하지 않는다.
    when(report.getReviewedBy()).thenReturn(null);
    when(report.getReviewedAt()).thenReturn(null);
    when(report.getRejectionReason()).thenReturn(null);

    return report;
  }

  /** 테스트에 사용할 가상의 첨부파일 엔티티를 생성한다. */
  private ReportAttachment createAttachment() {

    ReportAttachment attachment = mock(ReportAttachment.class);

    when(attachment.getId()).thenReturn(801L);
    when(attachment.getOriginalName()).thenReturn("work_photo.jpg");
    when(attachment.getContentType()).thenReturn("image/jpeg");
    when(attachment.getSizeBytes()).thenReturn(102400L);

    return attachment;
  }
}
