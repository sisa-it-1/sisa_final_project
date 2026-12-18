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

## T07 연동 확정 사항: 화면 권한 및 충돌 처리

이 절은 Task 공개 계약에 따른 화면 표시 및 오류 처리 규칙이다.
기존 화면 설계의 권한·version 관련 후보 설명과 충돌하는 경우
이 절 및 [API 설계](api-design.md)를 우선 적용한다.

### 제출 및 검토 버튼

| 화면 동작 | 표시 및 활성화 조건 |
|---|---|
| 최초 제출 | canSubmit 및 ASSIGNED, Report 자체 조건 충족 |
| 재제출 | canSubmit 및 REJECTED, Report 자체 조건 충족 |
| 승인 | canReview 및 IN_REVIEW, 최신 SUBMITTED Report |
| 반려 | canReview 및 IN_REVIEW, 최신 SUBMITTED Report |

canSubmit 및 canReview는 Task 측 사전 판단 정보이다.
Report 자체 권한, 최신 회차, 첨부 조건도 함께 확인한다.

프론트엔드에서 버튼을 숨기는 것만으로 인가를 구현하지 않는다.
서버에서 모든 실제 변경 요청을 다시 검증한다.

권한 플래그가 아직 조회되지 않았거나 조회에 실패한 경우
변경 버튼을 활성화하지 않는다.

### Version 전달

- 제출·재제출에는 배정 상세에서 조회한 assignmentVersion을 사용한다.
- 승인·반려에는 Report 상세에서 조회한 Report version을 사용한다.
- 두 version을 서로 혼용하지 않는다.
- 사용자가 편집을 시작한 시점의 version을 유지한다.
- 충돌 발생 후 최신 version으로 자동 교체하여 재전송하지 않는다.
- 요청 진행 중에는 중복 제출·승인·반려 버튼을 비활성화한다.

### 오류 처리

| HTTP | 화면 처리 |
|---|---|
| 403 | 권한 부족 안내, 관련 변경 버튼 비활성화 |
| 404 | 대상이 존재하지 않거나 접근할 수 없음을 안내 |
| 409 | 상태·version·첨부 충돌 안내 및 최신 정보 재조회 |

TASK_VERSION_CONFLICT 및 TASK_INVALID_STATUS를 포함한
Task 오류와 Report 자체 오류를 공통 오류 처리 계약에 따라 처리한다.

조직 권한 오류가 반환될 수 있으므로 모든 403을
특정 Report 오류 코드 하나로 가정하지 않는다.

다른 회사 데이터의 존재 여부를 노출하지 않는다.

409 발생 시 입력 중인 메모를 가능한 범위에서 유지하되,
최신 배정 및 Report 정보를 다시 조회하여 사용자에게 확인시킨다.
첨부의 유효성 및 현재 상태도 다시 확인한다.

재조회 후에도 제출 또는 검토 조건이 충족되지 않으면
해당 버튼을 비활성화한다.

### 다국어 및 검증 범위

화면 안내는 기존 i18n 정책을 따른다.
서버 오류 코드와 사용자 표시 문구를 분리한다.

실제 화면 동작, API 오류 매핑, 중복 클릭 방지,
충돌 후 재조회는 Report 프론트엔드 통합 테스트에서 검증한다.

T07의 Backend 테스트 통과는 화면 구현 완료를 의미하지 않는다.
