# 보고 화면 설계

> Issue #28 (R01) · [담당 04 상세 개발지시서](https://drive.google.com/file/d/1zpPsSOVu6IjudV8Y2DF2wfij4gA3REpE/view) 반영 · 팀 검토 초안 (구현/테스트 및 합의 완료 아님)

12_09 Screen Design v0.1 PART 17–18 기준 검토 초안. 모바일 우선, UI 기본 일본어. 메뉴 숨김만으로 보안을 보장하지 않으며 서버 권한 검증 필수.

| 화면 | 경로 | 관련 API |
|---|---|---|
| RPT-01 業務報告 | /assignments/:assignmentId/report/new | TASK-API-09, RPT-API-01~04 |
| RPT-02 報告履歴 | /assignments/:assignmentId/reports | TASK-API-09, RPT-API-05 |
| RPT-03 報告確認待ち | /reports/review-queue | RPT-API-07, ORG-API-06 |
| RPT-04 報告詳細 | /reports/:reportId | RPT-API-02,06,08,09, TASK-API-09 |

## RPT-01 작성/재제출

업무 상세 및 기한 표시, canSubmit 확인, 메모 입력, 사진 선택/미리보기/삭제, 제출. JPEG/PNG 1–3장, 최대 5MB/장 제안. 각 사진 업로드 후 STAGED ID 저장, 제거 시 DELETE. assignmentVersion과 함께 제출. 중복 클릭 방지. 409 발생 시 배정 재조회 및 필요한 사진 재업로드. 반려 후 새로운 사진·회차 생성. 413/415/503 오류별 안내.

## RPT-02 이력

최신 회차부터 상태·제출 일시 표시, 상세 링크. 반려 후 재제출 버튼은 canSubmit 및 상태 확인 후 표시. 과거 회차 수정/삭제 불가. 빈 목록과 오류를 구분.

## RPT-03 검토 대기

권한이 있는 관리자만 접근. 지점 필터, 페이지, 제출 순서 목록. 최신 SUBMITTED만 표시. 이미 검토된 행 제외. 제목/작성자 이름 DTO 추가는 협의 필요.

## RPT-04 상세/검토

메모, 사진, 제출·검토 정보, 반려 이유, 상태. 사진은 인증 헤더 포함 binary GET 후 Blob URL 사용 및 해제. 최신 SUBMITTED 및 검토 권한 보유 시 승인/반려 표시. 반려 사유 필수. version 전송, 409 상세 재조회, 성공 후 배정 상태 갱신.

## 일본어 상태 표시

배정 ASSIGNED=対応待ち, IN_REVIEW=確認待ち, APPROVED=完了, REJECTED=差戻し, CANCELLED=取消済み. 보고 SUBMITTED=確認待ち, APPROVED=承認済み, REJECTED=差戻し.

## 인수 테스트

E2E-04: 두 지점 배포 → 사진 제출 → 반려 → 재제출 → 승인. 회차 2개 보존, 1/2 완료. E2E-06: 다른 회사/무권한 지점 접근 거부. 사진/권한/동시성 관련 UI 오류 처리 검증.

## 04번 지시서 보완: R09 파일 구조 (후보)

`src/features/report/` 아래 pages: ReportFormPage, ReportHistoryPage, ReviewQueuePage, ReportDetailPage. components: AttachmentPicker, AttachmentPreview, ReportStatusLabel, ReportMemoForm, ReviewActions, RejectDialog, ReportHistoryList. `api/reportApi.js`에 RPT API 9개 래퍼, `mocks/report.js`에 301/701/702/801/802 예시.

공통 Axios + Authorization/CSRF/refresh 계약을 이용하고 사진은 `responseType: 'blob'`, `URL.createObjectURL`로 표시 후 변경/종료 시 `URL.revokeObjectURL`. multipart boundary는 브라우저에 맡긴다. 409 시 재조회 및 메모 입력 보존, 필요한 사진 재업로드. 회사 전환 시 업로드·미리보기·이전 회사 캐시 정리. 사진 실패 시 본문은 유지. 실제 API 완성 전 mock UI 개발 가능. NTF 화면은 공동 소유자 확정 후 진행.
