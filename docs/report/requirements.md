# 업무 수행 및 보고 요구사항 (Report)

> Issue #28 (R01) · [담당 04 상세 개발지시서](https://drive.google.com/file/d/1zpPsSOVu6IjudV8Y2DF2wfij4gA3REpE/view) 반영 · 팀 검토 초안 (구현/테스트 및 합의 완료 아님)

- 담당: 문재혁 (4번), MVP 2 / P0
- 상태: 12_09 설계서 v0.1 기반 검토 초안. 구현·테스트 완료를 의미하지 않는다.
- 출처: [12_09 공유 문서](https://drive.google.com/drive/folders/1y5z9eXRJxX3_JQO0VHW85Sa2Xp3o8bIV)의 기획서, 요구사항 정의서, 아키텍처, DB/API/화면 설계서, 팀 개발 시작 가이드.

| ID | 요구사항 | 인수 조건 |
|---|---|---|
| RPT-001 | 수행 대상 확인 | TASK-API-09의 배정 상세, 허용된 수행자만 접근 |
| RPT-002 | 메모 작성 | 배정과 인증된 작성자에 연결, 사칭 불가 |
| RPT-003 | 사진 업로드 및 접근 | 실제 파일 형식·크기 검증, 비허용 파일·타 회사 접근 거부, 비공개 저장 |
| RPT-004 | 보고 제출 | 보고·첨부·배정 상태를 한 DB 트랜잭션으로 반영, 중복 제출 및 롤백 검증 |
| RPT-005 | 상세 및 이력 | 작성자/허용 검토자가 원문·사진·검토 결과 조회, 과거 회차 보존 |
| RPT-006 | 검토 대기 목록 | 허용 회사·지점의 최신 SUBMITTED만 조회, 직원 접근 거부 |
| RPT-007 | 승인 | 최신 SUBMITTED만 승인, 검토자·시간 기록, 해당 배정만 APPROVED |
| RPT-008 | 반려 | 반려 사유 필수, 검토 결과 보존, 배정 REJECTED |
| RPT-009 | 재제출 | 반려된 배정에 신규 회차·첨부 생성, 이전 기록 불변 |

## 상태 및 연계

- 보고: SUBMITTED → APPROVED 또는 REJECTED. 재제출은 기존 보고 상태 변경이 아니라 새 행 생성.
- 배정: ASSIGNED → IN_REVIEW → APPROVED 또는 REJECTED → IN_REVIEW. CANCELLED는 제출 불가. 배정 상태는 TASK 담당자 소유.
- CurrentActorProvider, MembershipAccess, AssignmentAccess, AssignmentTransitions 계약 사용. 상대 도메인의 Repository를 직접 변경하지 않는다.
- 알림은 3·4번 공동 협의, 핵심 DB 커밋 이후 처리. NFR-001~005 및 E2E-04/06 연계.

## 협의 사항

점장·본사 승인 범위, 공용 배정 수행자, 작성자/검토자 조회 범위, 잠금 순서·버전 계약, 파일 필수 여부 및 개수/용량·저장소·만료 청소, 알림 수신자 및 담당. 문서에 제안된 값은 팀 승인 후 확정한다.

## 테스트

정상 제출·반려·재제출·승인, 타 회사/지점/타인 접근 차단, 중복 요청과 동시 승인·반려, 버전 충돌, 파일 소유·배정 불일치, 제출 실패 롤백, 두 지점 중 한 지점만 승인되는 E2E. MockMvc 및 Testcontainers 사용. 운영 인증 우회 금지.

## 04번 개발지시서 기반 작업 추적 (Issue #28 / R01)

| 작업 ID | 작업 | 선행 조건 |
|---|---|---|
| R01 | 설계·연동 계약 | 담당자 협의 및 설계 PR |
| R02 | 보고·첨부 DB 및 제약 테스트 | V2/V3 반영, V4 번호 승인 |
| R03 | Entity·Repository | R02 |
| R04 | FileStorage·업로드 | R01/R03 (저장소 단위 테스트 선행 가능) |
| R05 | 첨부 조회·삭제·만료 | R04 |
| R06 | 제출·재제출 | R03~R05 및 배정 계약 |
| R07 | 이력·상세 | R06 |
| R08 | 검토 목록·승인·반려 | R06/R07 |
| R09 | React 4개 화면 | Mock UI 선행 가능, API 연동 후 검증 |
| R10 | 통합 테스트·인계 | 핵심 흐름 완료, 알림은 P1 공동 협의 |

R01~R10은 실제 GitHub Issue 번호가 아닌 개발지시서의 작업 ID다. 현재 Issue #28은 R01만 대상으로 한다.

### 연동 합의 체크리스트 (미확정)

- [ ] 김지훈: Actor의 TENANT scope/tenantId, CurrentActorProvider, BaseTimeEntity, 오류 형식, Flyway 버전, 파일 저장 정책.
- [ ] 장은지: HQ_ADMIN/MANAGER 검토 범위, 공용 배정의 과거 보고 조회, 자기 보고 승인 허용 여부, 소속 해제 처리.
- [ ] 정원준: AssignmentView의 canSubmit/canReview 및 version, 잠금 조회/expectedVersion, 상태 전이, 취소 시 보고 이력 조회, 알림 단일 소유자.
- [ ] 파일 정책: JPEG/PNG, 최대 5MB/장, 1~3장, 임시 24시간, 이미지 픽셀 및 사용자별 임시 파일 한도, 로컬/S3, 삭제 실패 내구성 있는 재시도.

### 범위 제외 및 인수

업무 원본/배정 직접 변경, 보고 수정·삭제 API, 공개 파일 URL, 임시 보고 DB 저장, 실시간 알림은 범위 외. NTF-API-01/02는 공동 담당 후보(P1). E2E-04: 301의 701/801 반려 → 702/802 신규 회차 승인, 301 APPROVED, 302 ASSIGNED, 집계 1/2; 기존 사진·본문·반려 사유 유지. 타 회사·무권한 지점·소속 해제 접근 거부.

## T07 연동 계약 확정 및 잔여 요구사항

이 절은 PR #137에서 구현된 Task 공개 계약을 반영한다.
기존 요구사항의 연동 후보 또는 협의 사항과 충돌하는 경우
이 절과 [API 설계](api-design.md)의 확정 계약을 우선 적용한다.

### Task 측 구현 완료

| 항목 | 상태 |
|---|---|
| AssignmentAccess.requireAccessible | 구현 및 검증 완료 |
| AssignmentMutationAccess.requireForMutation | 구현 및 검증 완료 |
| AssignmentTransitions.transition | 구현 및 검증 완료 |
| AssignmentView.canSubmit | 구현 및 검증 완료 |
| AssignmentView.canReview | 구현 및 검증 완료 |
| Assignment expectedVersion | 구현 및 검증 완료 |
| Task → Assignment 잠금 순서 | 구현 및 검증 완료 |
| 외부 트랜잭션 참여 및 롤백 | Task 측 검증 완료 |

### 확정된 업무 규칙

- 인증된 TENANT scope 및 실제 유효 소속을 사용한다.
- 제출은 대상 지점 직원의 본인 지정 또는 지점 공통 배정에 한한다.
- 실제 제출 시 EXECUTE_TASK 권한을 확인한다.
- 승인·반려는 본사 관리자 또는 해당 지점 관리자에게 허용한다.
- 실제 검토 시 REVIEW_TASK 권한을 확인한다.
- 부모 Task는 PUBLISHED 상태여야 한다.
- ASSIGNED 또는 REJECTED에서 IN_REVIEW로 전이할 수 있다.
- IN_REVIEW에서 APPROVED 또는 REJECTED로 전이할 수 있다.
- 조회 권한과 작업별 권한을 상태·version 충돌보다 먼저 검증한다.
- 제출 요청의 assignmentVersion을 검증한다.
- 검토 요청의 Report version은 Assignment version과 구분한다.
- canSubmit 및 canReview는 최종 서버 인가를 대체하지 않는다.
- Report 및 Assignment의 DB 변경은 동일 트랜잭션으로 처리한다.

### Report 측 인수 조건 및 통합 검증 결과

아래 항목은 T07의 Task 테스트만으로 완료 처리하지 않는다.

- [x] 실제 Task 공개 인터페이스를 이용한 Report 제출·재제출.
- [x] 실제 Task 공개 인터페이스를 이용한 승인·반려.
- [x] Report·Attachment·Assignment의 DB 원자성 검증.
- [x] 중복 제출 및 중복 회차 생성 방지.
- [x] 동시 승인·반려의 정합성 검증.
- [ ] 담당자 변경과 제출 간 경합 검증.
- [x] Report 자체 접근 권한 및 테넌트 분리 검증.
- [x] 상태·version 충돌 오류의 HTTP 응답 검증.
- [ ] 외부 파일 저장소 보상 및 커밋 이후 알림 검증.

ReportHistoryAccess는 향후 배포된 Task 취소 정책 확장용
후보 계약으로 유지하며 현재 구현 완료 범위에 포함하지 않는다.

기존 업무 요구사항, 첨부 제한, 화면 범위 및 API 구조는
이 문서 변경만으로 확정하거나 변경하지 않는다.


## PR #148 머지 후 Report 백엔드 인수 상태

| 요구사항 | 현재 구현 및 검증 |
|---|---|
| RPT-001 | Task API 및 실제 배정 접근 계약 연동 |
| RPT-002 | 인증 사용자에게 연결된 보고 메모 |
| RPT-003 | 업로드·조회·삭제·만료 정리 구현 |
| RPT-004 | 제출·상태 전이의 DB 원자성 검증 |
| RPT-005 | 상세·회차 이력 및 첨부 접근 구현 |
| RPT-006 | 권한 범위 내 최신 검토 대기 목록 |
| RPT-007 | 승인 및 배정 상태 전이 |
| RPT-008 | 반려 사유와 검토 정보 기록 |
| RPT-009 | 신규 회차 재제출 및 기존 이력 보존 |

구현된 기본 첨부 정책은 JPEG/PNG, 최대 5MiB,
보고당 1~3개, STAGED 보존 24시간이다.

### 검증 완료

- 실제 인증·회사 선택·JWT 연동.
- 제출, 반려, 재제출, 승인 업무 흐름.
- 테넌트·지점·담당자·역할별 접근 제한.
- Report 및 Assignment version 검증.
- 동시 제출, 동시 검토, 첨부 삭제 경합.
- 외부 트랜잭션 롤백 및 정상 재시도.
- 다중 테넌트 만료 첨부 정리 및 동시 Cleanup.
- 조건부 Cleanup 스케줄러 및 Docker 파일 저장 환경.

### 후속 검토 및 운영 과제

- 실제 브라우저 기반 R09 프론트엔드 연동 및 E2E.
- 프로젝트 전체 Backend 최종 회귀 검증.
- 배포된 Task 취소 정책과 ReportHistoryAccess.
- 알림 발송 정책 및 커밋 후 처리.
- 사용자별 임시 파일 누적 한도와 저장소 운영 정책.
- 파일 삭제 실패의 영속적인 재시도 및 고아 파일 대조.
- 다중 인스턴스 Cleanup 및 장애 복구 운영 정책.

자동 Cleanup은 이러한 운영 과제와 별도로 구현 및 검증되었으나,
현재 기본 배포 설정에서는 비활성화한다.

본 절의 구현 기록은 모든 신규 운영 정책에 대한
팀 합의가 완료되었다는 의미가 아니다.
