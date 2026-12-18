# 보고 도메인 API 설계

> Issue #28 (R01) · [담당 04 상세 개발지시서](https://drive.google.com/file/d/1zpPsSOVu6IjudV8Y2DF2wfij4gA3REpE/view) 반영 · 팀 검토 초안 (구현/테스트 및 합의 완료 아님)

12_09 API Design v0.1 PART 18–20 기준 검토 초안. TENANT 인증 및 현재 회사·지점·수행/검토 권한 필요. ID는 JSON 문자열, 시각은 UTC ISO-8601, 성공은 DTO, 실패는 ProblemDetail + code. 페이지는 items/page/size/totalElements/totalPages.

| API ID | Method / Path | 요구사항 | 응답 |
|---|---|---|---|
| RPT-API-01 | POST /api/assignments/{assignmentId}/attachments | RPT-003 | 201 AttachmentResponse |
| RPT-API-02 | GET /api/attachments/{attachmentId}/content | RPT-003,005 | 200 binary |
| RPT-API-03 | DELETE /api/attachments/{attachmentId} | RPT-003 | 204 |
| RPT-API-04 | POST /api/assignments/{assignmentId}/reports | RPT-002,004,009 | 201 ReportSubmitResponse |
| RPT-API-05 | GET /api/assignments/{assignmentId}/reports | RPT-005,009 | 200 Page<ReportSummary> |
| RPT-API-06 | GET /api/reports/{reportId} | RPT-005,009 | 200 ReportDetailResponse |
| RPT-API-07 | GET /api/reports/review-queue | RPT-006 | 200 Page<ReportSummary> |
| RPT-API-08 | POST /api/reports/{reportId}/approve | RPT-007 | 200 ReviewResponse |
| RPT-API-09 | POST /api/reports/{reportId}/reject | RPT-008 | 200 ReviewResponse |

## 제출 계약 (RPT-API-04)

Path: assignmentId. Body: ReportSubmitRequest.

```json
{"memo":"ポスターを交換しました","attachmentIds":["801"],"assignmentVersion":1}
```

201:

```json
{"id":"701","assignmentId":"301","revisionNo":1,"status":"SUBMITTED","assignmentStatus":"IN_REVIEW","version":0,"submittedAt":"2026-12-09T01:00:00Z"}
```

메모 1–10000자, 첨부 1–3개(제안), 중복 ID 거부, assignmentVersion 필수. tenantId/제출자 ID는 인증에서만 결정. ASSIGNED/REJECTED만 제출 허용. 배정 잠금·버전 검증 후 새 회차 저장, 같은 업로더·회사·배정의 만료 전 STAGED 파일만 ATTACHED 전환, AssignmentTransitions로 IN_REVIEW. 하나라도 실패하면 DB 변경 롤백.

## 사진

01 multipart file 1개: 배정 접근 및 상태 검사, MIME/실제 파일 검증, JPEG/PNG 5MB/장 제안. 반환 id, assignmentId, status, originalName, contentType, sizeBytes, expiresAt. 저장 키 비공개. FileStorage로 로컬/S3 분리.
02 STAGED 업로더 및 만료 검사, ATTACHED 보고 조회 권한 검사, private/no-store 바이너리.
03 STAGED 업로더만 삭제, ATTACHED 삭제 거부. 외부 저장소 실패 및 고아 파일 정리 정책 필요.

## 조회 및 검토

05 회차 DESC, page=0&size=20. 06 본문·첨부 contentUrl·제출/검토 시각·작성자/검토자·반려 사유·version 반환. 07 branchId 선택, 최신 SUBMITTED만 submittedAt ASC, id ASC, 허용 검토 범위 필터.
08 {"version":0}, 09 {"reason":"位置を修正してください","version":0}; 최신 SUBMITTED 및 배정 IN_REVIEW, 권한·버전 확인, 보고 상태와 배정 상태 동일 트랜잭션으로 변경. ReviewResponse: id, status, assignmentStatus, reviewedBy, reviewedAt, version, rejectionReason. 반려 사유 1–1000자. 알림은 커밋 후.

## 오류 및 통합

400 COMMON_VALIDATION_FAILED / RPT_FILE_INVALID, 403 RPT_FORBIDDEN, 404 RPT_NOT_FOUND, 409 RPT_STATE_CONFLICT / RPT_ATTACHMENT_CONFLICT, 413 RPT_FILE_TOO_LARGE, 415 RPT_FILE_TYPE_UNSUPPORTED, 503 RPT_STORAGE_UNAVAILABLE. 타 회사 404, 동일 회사 권한 부족 403 제안. 실제 오류 코드·계약은 팀 합의.

CurrentActorProvider → MembershipAccess → AssignmentAccess → ReportService → Repository + AssignmentTransitions. 실제 계약 미구현 시 테스트 대역 사용, 운영 permitAll 금지. TASK-API-09로 배정 상세/권한·version 연계. 테스트에 API ID 기록.

## 04번 지시서 보완: 공개 연동 계약 (후보, R01)

```java
// 담당 1/2 제공 계약 후보: 인증 컨텍스트와 유효 소속 검증
Actor actor = currentActorProvider.requireActor();
// TENANT scope 및 tenantId 필수
membershipAccess.requireTenant(actor.userId(), actor.tenantId());
AssignmentView view = assignmentAccess.requireAccessible(actor, assignmentId);
```

```java
// 담당 3 제공 계약 후보
public interface AssignmentAccess {
  AssignmentView requireAccessible(Actor actor, Long assignmentId);
}
public interface AssignmentTransitions {
  void transition(Actor actor, Long assignmentId,
      AssignmentStatus expected, AssignmentStatus next);
}
// 담당 4 제공: 취소 검증용 읽기 전용 계약 후보
public interface ReportHistoryAccess {
  boolean hasReportHistory(Long tenantId, Long assignmentId);
}
```

AssignmentView 후보: assignmentId, tenantId, branchId, assigneeMembershipId, status, version, canSubmit. canReview·잠금 조회·expectedVersion 확장은 담당 3과 합의한다. 위 코드는 시그니처 논의용이며 저장소에 이미 존재한다고 가정하지 않는다. 이력 조회는 배정 잠금 후 호출, 조회 전용 Bean 분리로 순환 의존 방지. Task → 배정 → Report → 첨부 ID 순서 잠금, 전이는 REQUIRED(동일 DB 트랜잭션), REQUIRES_NEW 금지. 제출 대상은 PUBLISHED의 ASSIGNED/REJECTED만, 지정 본인 또는 허용 공용 배정 수행자.

### 사진 저장소 계약 및 보상

FileStorage 후보: store(key, stream, length, contentType), open(key), delete(key). LocalFileStorage 우선, S3는 배포 협의. FileValidator는 실제 디코딩/형식, 선언 MIME, 확장자, 바이트 및 이미지 크기 검증. StorageProperties: root/bucket, maxFileSize, stagedTtl. 서버 UUID 키, 원본 이름은 표시용. 파일 저장 후 짧은 DB 트랜잭션에서 배정 권한/상태 재확인 후 STAGED 메타데이터 저장. DB 실패 시 저장 객체 삭제 보상, 실패 기록/재시도. AttachmentCleanupJob은 expires_at <= now인 STAGED만 제한 건수 조회 및 잠금 후 재확인. ATTACHED 삭제 금지. 내구성 있는 삭제 실패 재시도 및 503 응답 정책은 합의 필요.

### 구현 패키지 및 검증

`com.sisa.domain.report/{controller,service,repository,entity,dto/request,dto/response,error,storage,api}`. 클래스명 후보: AttachmentController/Service, FileValidator, FileStorage, LocalFileStorage, StorageProperties, AttachmentCleanupJob, ReportService, ReportQueryService, ReviewQueryService, ReportReviewService. DTO로만 응답하며 storageKey 비공개.

- R06 제출: 잠금·assignmentVersion 일치, REJECTED일 때 최신 보고 REJECTED 확인, 첨부 ID 순서 잠금, 같은 회사/배정/업로더 및 만료 전 STAGED 확인 → 새 회차, 첨부 연결, IN_REVIEW, flush/commit. 중복 전송은 상태/버전으로 거부.
- R08 검토: 최신 SUBMITTED 및 IN_REVIEW, report version과 검토 권한 확인. 검토 목록과 count에 동일한 범위 필터 적용. 승인/반려 후 알림은 커밋 이후 별도 처리; NTF API 01/02 및 event_key 중복 방지는 담당 3과 협의.
- MockMvc 9 API, ProblemDetail/CSRF/REST Docs, FileValidator/LocalFileStorage 단위 테스트, Testcontainers 동시성·롤백, 실제 JWT 연동은 별도 검증. 운영 인증 우회 금지.

## RPT-API-05~07 구현 및 테스트 결과 (2026-12-15)

관련 Issue: #93

### 구현 완료 항목

- RPT-API-05: 업무 보고 이력 조회
- RPT-API-06: 업무 보고 상세 조회
- RPT-API-07: 승인 대기 목록 조회
- 조회 응답 DTO 4개 구현
- Repository 페이지 조회 및 최신 회차 필터링
- 회사 및 업무 배정 범위 필터링
- 본인이 제출한 보고서의 검토 대상 제외
- 목록 조회 및 countQuery 조건 일치
- ReportQueryAccess 연동 계약 정의
- ReportQueryService 구현
- ReportQueryController 구현
- ReportQueryConfiguration 구현

### 페이지 처리 정책

- 기본 페이지 번호: 0
- 기본 페이지 크기: 20
- 최대 페이지 크기: 100 (임시 정책)
- 보고 이력: revisionNo DESC
- 승인 대기 목록: submittedAt ASC, id ASC

### 테스트 결과

| 테스트 구분 | 테스트 수 | 결과 |
|---|---:|---|
| ReportQueryResponseTest | 6 | PASS |
| ReportQueryServiceTest | 12 | PASS |
| ReportQueryControllerTest | 10 | PASS |
| 신규 테스트 합계 | 28 | PASS |
| 보고 도메인 전체 테스트 | 200 | PASS |

- 실패: 0
- 오류: 0
- 건너뜀: 0
- Spotless Check: SUCCESS
- 강제 재컴파일 및 재테스트: SUCCESS

### 미완료 및 연동 예정 항목

- V3 업무 배정 테이블 머지 이후 DB 통합 테스트
- 실제 인증 및 회사 소속 권한 연동
- 지점 및 업무 배정 접근 권한 연동
- JWT 및 Spring Security 통합 검증
- 조회 API 조건부 활성화 검증
- 프론트엔드 연동
- 전체 프로젝트 통합 테스트 재수행

현재 조회 API는 app.report.query.enabled 설정으로 조건부 활성화한다.
실제 권한 구현체 연동 전까지 기본 비활성화 상태를 유지한다.

