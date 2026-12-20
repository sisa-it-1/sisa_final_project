import { protectedApi } from "@/api/protectedApi"


// 업무 보고서 제출 및 재제출
export function submitReport(assignmentId, request, signal) {
  return protectedApi.post(
    `/assignments/${assignmentId}/reports`,
    request,
    { signal }
  )
}

// 특정 업무의 보고서 제출 이력 조회
export function getReportHistory(
  assignmentId,
  { page = 0, size = 10, signal } = {}
) {
  return protectedApi.get(
    `/assignments/${assignmentId}/reports`,
    {
      params: { page, size },
      signal,
      replay: true,
    }
  )
}

// 보고서 상세 조회
export function getReportDetail(reportId, signal) {
  return protectedApi.get(`/reports/${reportId}`, {
    signal,
    replay: true,
  })
}

// 승인 대기 보고서 목록 조회
export function getReviewQueue(
  { branchId, page = 0, size = 10, signal } = {}
) {
  const params = { page, size }

  // 지점 ID가 지정된 경우 해당 지점의 보고서만 조회
  if (branchId) {
    params.branchId = branchId
  }

  return protectedApi.get("/reports/review-queue", {
    params,
    signal,
    replay: true,
  })
}

// 보고서 승인
export function approveReport(reportId, version, signal) {
  return protectedApi.post(
    `/reports/${reportId}/approve`,
    { version },
    { signal }
  )
}

// 보고서 메모와 반려 사유 번역 (TRN-API-03)
export function translateReport(reportId, targetLanguage, signal) {
  return protectedApi.post(
    `/reports/${reportId}/translations`,
    { targetLanguage },
    { signal }
  )
}

// 보고서 반려
export function rejectReport(reportId, reason, version, signal) {
  return protectedApi.post(
    `/reports/${reportId}/reject`,
    { reason, version },
    { signal }
  )
}

// 보고서 첨부파일 삭제
export function deleteAttachment(attachmentId, signal) {
  return protectedApi.delete(
    `/attachments/${attachmentId}`,
    { signal }
  )
}
// 업무 보고 사진 업로드
export function uploadAttachment(assignmentId, file, signal) {
  return protectedApi.post(
    `/assignments/${assignmentId}/attachments`,
    file,
    { signal }
  )
}

// 첨부된 실제 이미지 조회
export function getAttachmentContent(attachmentId, signal) {
  return protectedApi.get(
    `/attachments/${attachmentId}/content`,
    {
      signal,
      replay: true,
    }
  )
}