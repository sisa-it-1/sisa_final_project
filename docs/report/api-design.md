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

공백이 아닌 메모 1–10000자, 첨부 1–3개(구현 기준), 중복 ID 거부, assignmentVersion 필수. tenantId/제출자 ID는 인증에서만 결정. ASSIGNED/REJECTED만 제출 허용. AssignmentMutationAccess.requireForMutation으로 Task·배정 잠금을 먼저 획득하고, 제출 권한과 클라이언트 assignmentVersion을 검증한 후 새 회차 저장, 같은 업로더·회사·배정의 만료 전 STAGED 파일만 ATTACHED 전환, 클라이언트 assignmentVersion과 일치함을 검증한 잠금 컨텍스트의 version을 AssignmentTransitions.transition에 전달하여 IN_REVIEW. 하나라도 실패하면 DB 변경 롤백.

## 사진

01 multipart file 1개: 배정 접근 및 상태 검사, MIME/실제 파일 검증, JPEG/PNG 최대 5MiB/장. 반환 id, assignmentId, status, originalName, contentType, sizeBytes, expiresAt. 저장 키 비공개. FileStorage로 로컬/S3 분리.
02 STAGED 업로더 및 만료 검사, ATTACHED 보고 조회 권한 검사, private/no-store 바이너리.
03 STAGED 업로더만 삭제, ATTACHED 삭제 거부. 외부 저장소 실패 및 고아 파일 정리 정책 필요.

## 조회 및 검토

05 회차 DESC, page=0&size=20. 06 본문·첨부 contentUrl·제출/검토 시각·작성자/검토자·반려 사유·version 반환. 07 branchId 선택, 최신 SUBMITTED만 submittedAt ASC, id ASC, 허용 검토 범위 필터.
08 {"version":0}, 09 {"reason":"位置を修正してください","version":0}; Task·배정 잠금을 먼저 획득한 후 최신 Report를 잠금 조회한다. 검토 권한을 먼저 확인한 후 클라이언트 Report version, 최신 SUBMITTED 및 배정 IN_REVIEW를 검증한다. Report version과 Assignment version은 별개이며, 검증된 Assignment version을 AssignmentTransitions에 전달한다. 보고 상태와 배정 상태는 동일 트랜잭션으로 변경한다. ReviewResponse: id, status, assignmentStatus, reviewedBy, reviewedAt, version, rejectionReason. 반려 사유 1–1000자. 알림은 커밋 후.

## 오류 및 통합

400 COMMON_VALIDATION_FAILED / RPT_FILE_INVALID, 403 RPT_FORBIDDEN, 404 RPT_NOT_FOUND, 409 RPT_STATE_CONFLICT / RPT_ATTACHMENT_CONFLICT, 413 RPT_FILE_TOO_LARGE, 415 RPT_FILE_TYPE_UNSUPPORTED, 503 RPT_STORAGE_UNAVAILABLE. 타 회사 대상은 tenant-scoped 조회로 차단하며, Report 및 Task의 대상 없음 오류는 404, 권한 부족은 403을 사용한다. 기존 Task·Organization 오류 계약도 전파될 수 있다.

조회: 인증된 Actor 해결 → MembershipAccess → AssignmentAccess → Report 조회.

변경: 인증된 Actor 해결 → ReportService의 REQUIRED 트랜잭션 → AssignmentMutationAccess → Report/Attachment 잠금 및 검증 → AssignmentTransitions → commit. Task 공개 계약은 T07에서 구현되었으므로 실제 인터페이스를 사용한다. 단위 테스트에서는 테스트 대역을 사용할 수 있으나 통합 테스트에서는 실제 Spring Bean 및 DB를 사용한다. 운영 permitAll 금지. TASK-API-09로 배정 상세/권한·version 연계. 테스트에 API ID 기록.

## 04번 지시서 보완: 공개 연동 계약 (T07 구현 기준, R01)

Task 측 공개 인터페이스는 PR #137에서 구현되었으며,
Report 도메인은 아래 계약을 사용한다.

상세한 Task 측 권한 및 동시성 계약은
[Task 설계 문서](../task/TASK-DESIGN.md)를 참조한다.

### 인증 및 Actor 해결

- 인증된 TENANT scope와 선택된 tenantId를 사용한다.
- 기존 인증 및 조직 권한 계약을 이용하여 AssignmentActor를 해결한다.
- tenantId, userId, tenantMembershipId 및 역할을 요청 본문에서 신뢰하지 않는다.
- 다른 회사의 Assignment, Report, Attachment 접근을 차단한다.
- 상대 도메인의 Repository나 Entity를 직접 변경하지 않는다.

### 실제 공개 인터페이스

```java
public interface AssignmentAccess {
    AssignmentView requireAccessible(
        AssignmentActor actor,
        Long assignmentId);
}

public interface AssignmentMutationAccess {
    AssignmentView requireForMutation(
        AssignmentActor actor,
        Long assignmentId);
}

public interface AssignmentAttachmentCleanupAccess {
    void lockForAttachmentCleanup(
        Long tenantId,
        Long assignmentId);
}

public interface AssignmentTransitions {
    void transition(
        AssignmentActor actor,
        Long assignmentId,
        TaskAssignmentStatus expected,
        TaskAssignmentStatus next,
        Long expectedVersion);
}
```

```java
public record AssignmentView(
    Long assignmentId,
    Long tenantId,
    Long branchId,
    Long assigneeMembershipId,
    TaskAssignmentStatus status,
    Long version,
    boolean canSubmit,
    boolean canReview) {}
```

패키지:

| 타입 | 패키지 |
|---|---|
| AssignmentAccess | com.sisa.domain.task.api |
| AssignmentMutationAccess | com.sisa.domain.task.api |
| AssignmentTransitions | com.sisa.domain.task.api |
| AssignmentAttachmentCleanupAccess | com.sisa.domain.task.api |
| AssignmentView | com.sisa.domain.task.api |
| AssignmentActor | com.sisa.domain.task.service |
| TaskAssignmentStatus | com.sisa.domain.task.entity |

### 인터페이스 사용 기준

| 인터페이스 | 용도 | 트랜잭션 |
|---|---|---|
| AssignmentAccess | 상세 및 이력 조회, 조회 권한 확인 | REQUIRED / readOnly |
| AssignmentMutationAccess | 변경 전 Task·Assignment 잠금 및 조회 권한 확인 | MANDATORY |
| AssignmentTransitions | 최종 권한·Version·상태 검증 및 상태 전이 | REQUIRED |
| AssignmentAttachmentCleanupAccess | 내부 Cleanup용 잠금 획득 | MANDATORY |

`requireAccessible`은 쓰기 잠금을 획득하지 않는다.

`requireForMutation`은 이미 시작된 쓰기 가능한 트랜잭션을
필수로 요구한다. 외부 트랜잭션이 없거나 readOnly인 경우 거부한다.

`requireForMutation`에서 반환된 AssignmentView는
변경 작업의 최종 인가를 대체하지 않는다.

`transition`은 상태 변경 후 saveAndFlush를 실행하지만
외부 트랜잭션을 독립적으로 커밋하지 않는다.

### 잠금 순서 및 트랜잭션

모든 관련 변경 작업은 아래 잠금 순서를 준수한다.

```text
Task
  -> TaskAssignment
    -> Report
      -> ReportAttachment (ID 오름차순)
```

- Report 서비스의 공개 변경 메서드는 쓰기 가능한 REQUIRED 트랜잭션을 사용한다.
- Report 또는 Attachment 잠금보다 먼저 requireForMutation을 호출한다.
- 동일한 Assignment에 대한 상태 전이는 기존 트랜잭션에 참여한다.
- 관련 DB 변경을 REQUIRES_NEW로 분리하지 않는다.
- 여러 Attachment를 잠그는 경우 ID 오름차순으로 획득한다.
- 복수 Report 또는 Assignment 잠금이 필요한 경우에도 일관된 ID 순서를 사용한다.
- 잠금 전에 변경 대상 Entity를 동일 영속성 컨텍스트에 미리 로딩하지 않는다.
- 잠금 획득만으로 이미 관리 중인 Entity의 최신성이 항상 보장되는 것은 아니다.
- 실패한 변경 요청의 예외를 무시하여 부분 커밋하지 않는다.

### 제출 및 재제출

1. 인증된 AssignmentActor를 해결한다.
2. 쓰기 가능한 REQUIRED 트랜잭션을 시작한다.
3. requireForMutation으로 Task·Assignment 잠금을 획득한다.
4. 대상 회사·지점 및 제출 권한(EXECUTE_TASK)을 확인한다.
5. 클라이언트 assignmentVersion과 잠금 조회 결과의 version을 비교한다.
6. 현재 배정 상태가 ASSIGNED 또는 REJECTED인지 확인한다.
7. 기존 Report가 있으면 잠금 조회하고 최신 회차와 상태를 검증한다.
8. Attachment를 ID 오름차순으로 잠금 조회한다.
9. 회사·배정·업로더·STAGED 상태·만료 여부를 검증한다.
10. 새 Report 회차를 생성하고 Attachment를 연결한다.
11. AssignmentTransitions.transition을 호출한다.
12. 모든 DB 변경이 성공한 경우에만 커밋한다.

허용되는 Assignment 상태 전이:

| 작업 | 현재 상태 | 다음 상태 |
|---|---|---|
| 최초 제출 | ASSIGNED | IN_REVIEW |
| 재제출 | REJECTED | IN_REVIEW |

재제출은 기존 Report를 수정하지 않고 새 회차를 생성한다.

제출 시 transition의 expectedVersion에는
클라이언트가 전달하고 검증을 통과한 assignmentVersion을 사용한다.
오래된 클라이언트 version을 최신 DB version으로
임의 교체해서는 안 된다.

### 승인 및 반려

1. 인증된 AssignmentActor를 해결한다.
2. 쓰기 가능한 REQUIRED 트랜잭션을 시작한다.
3. requireForMutation으로 Task·Assignment 잠금을 획득한다.
4. 대상 Report를 잠금 조회하고 회사·배정 관계를 확인한다.
5. 검토 권한(REVIEW_TASK 및 Report 자체 접근 권한)을 확인한다.
6. 클라이언트 Report version, 최신 회차, Report의 SUBMITTED 상태 및 Assignment의 IN_REVIEW 상태를 검증한다.
7. Report 상태, 검토자, 검토 시간 및 반려 사유를 갱신한다.
8. AssignmentTransitions.transition을 호출한다.
9. 모든 DB 변경이 성공한 경우에만 커밋한다.
10. 알림은 성공적인 커밋 이후 처리한다.

허용되는 Assignment 상태 전이:

| 작업 | 현재 상태 | 다음 상태 |
|---|---|---|
| 승인 | IN_REVIEW | APPROVED |
| 반려 | IN_REVIEW | REJECTED |

현재 검토 API 요청의 version은 Report 자체의 version이다.
Report version을 Assignment version으로 사용해서는 안 된다.

검토 API가 assignmentVersion을 별도로 받지 않는 경우,
잠금 아래에서 Report version, 최신 회차, Assignment 상태 및
대상 관계를 검증한 후 조회한 Assignment version을
transition의 expectedVersion으로 사용한다.

향후 검토 요청에 assignmentVersion을 추가한다면
해당 클라이언트 version도 독립적으로 검증해야 한다.

### canSubmit 및 canReview

canSubmit은 다음 조건에 대한 사전 판정 정보이다.

- 부모 Task가 PUBLISHED.
- Assignment가 ASSIGNED 또는 REJECTED.
- 해당 지점의 직원.
- 본인 지정 또는 지점 공통 배정.

실제 제출 시 EXECUTE_TASK 권한을 다시 확인해야 한다.

canReview는 다음 조건을 만족할 때 true이다.

- 부모 Task가 PUBLISHED.
- Assignment가 IN_REVIEW.
- 본사 관리자 또는 해당 지점의 관리자.
- MembershipAccess의 REVIEW_TASK 권한 확인 성공.

두 플래그는 UI 표시 및 사전 판단에 사용할 수 있지만,
실제 변경 작업의 최종 인가를 대체하지 않는다.

Report 자체의 작성자·검토자·최신 회차·상태·첨부 접근 권한은
Report 도메인에서 추가로 검증한다.

### 오류 및 검증 우선순위

| Task 오류 코드 | HTTP | 의미 |
|---|---:|---|
| TASK_NOT_FOUND | 404 | 대상 테넌트의 Assignment 또는 부모 Task 없음 |
| TASK_ACCESS_DENIED | 403 | 조회 또는 작업 권한 부족 등 |
| TASK_VERSION_CONFLICT | 409 | Assignment expectedVersion 불일치 |
| TASK_INVALID_STATUS | 409 | 허용되지 않은 전이 또는 상태 불일치 |

유효한 상태 전이 요청에서 Task 측 검증 순서는
조회 권한 및 작업별 권한 → Version → 현재 상태 →
부모 Task의 PUBLISHED 여부이다.

Report 서비스도 권한이 없는 사용자에게
Version 또는 상태 충돌 정보를 먼저 노출하지 않도록 설계한다.

조직 도메인의 MembershipAccess 오류는 기존 공통 오류 계약을 따른다.
모든 오류를 RPT_STATE_CONFLICT 또는 RPT_FORBIDDEN으로
일괄 변환하지 않는다.

Report 자체 오류 코드와 공통 ProblemDetail 응답의
세부 매핑은 Report 구현 및 API 테스트에서 확인한다.

### Rollback 및 외부 부수 효과

Report, Attachment 메타데이터 및 Assignment 상태 변경은
동일 DB 트랜잭션에서 원자적으로 처리한다.

AssignmentTransitions의 saveAndFlush 이후에도
외부 트랜잭션에서 실패하면 DB 변경은 롤백되어야 한다.

외부 파일 저장소와 알림 발송은 DB와 동일한
ACID 트랜잭션에 포함되지 않는다.
파일 저장 실패 및 고아 객체는 보상·재시도로 처리하고,
알림은 성공적인 커밋 이후 처리한다.

### 구현 및 검증 범위

Task 측 공개 계약과 실제 MySQL 통합 테스트 29개는
T07에서 구현 및 검증되었다.

전체 Backend 회귀 검증 결과:

- 총 3355개 테스트.
- 3354개 통과, 실패 0개, 오류 0개, 기존 Skip 1개.
- Task 테스트 151개 통과.

실제 Report·Attachment를 포함하는 통합 트랜잭션,
Report 자체 인가, 파일 저장소 보상 및 알림 처리는
Report 구현 단계에서 별도로 검증해야 한다.

잠금 경합 테스트는 검증한 실행 패턴의 정합성을 확인하며,
모든 실행 순서의 데드락 부재나 DB 내부 대기 위치를
완전히 증명하는 것은 아니다.

### 향후 취소 확장용 ReportHistoryAccess

기존 R01에서 제안한 보고 이력 조회 계약은
향후 배포된 Task의 취소 정책을 확장할 때 검토한다.

```java
public interface ReportHistoryAccess {
    boolean hasReportHistory(
        Long tenantId,
        Long assignmentId);
}
```

이 인터페이스는 후보 계약이며 T07에서 구현되었다는 의미가 아니다.

- 현재 DRAFT Task 취소에는 새로운 Report 연동을 요구하지 않는다.
- 배포된 Task 취소 정책 확장 시 실제 필요성을 다시 검토한다.
- 구현 시 Task 및 Assignment 잠금 이후 이력을 조회한다.
- 조회 전용 Bean을 분리하여 순환 의존을 방지한다.
- tenantId 조건을 포함하여 조회한다.

### 사진 저장소 계약 및 보상

FileStorage 후보: store(key, stream, length, contentType), open(key), delete(key). LocalFileStorage 우선, S3는 배포 협의. FileValidator는 실제 디코딩/형식, 선언 MIME, 확장자, 바이트 및 이미지 크기 검증. StorageProperties: root/bucket, maxFileSize, stagedTtl. 서버 UUID 키, 원본 이름은 표시용. 파일 저장 후 짧은 DB 트랜잭션에서 배정 권한/상태 재확인 후 STAGED 메타데이터 저장. DB 실패 시 저장 객체 삭제 보상, 실패 기록/재시도. AttachmentCleanupJob은 expires_at <= now인 STAGED만 제한 건수 조회 및 잠금 후 재확인. ATTACHED 삭제 금지. 내구성 있는 삭제 실패 재시도 및 503 응답 정책은 합의 필요.

### 구현 패키지 및 검증

`com.sisa.domain.report/{controller,service,repository,entity,dto/request,dto/response,error,storage,api}`. 클래스명 후보: AttachmentController/Service, FileValidator, FileStorage, LocalFileStorage, StorageProperties, AttachmentCleanupJob, ReportService, ReportQueryService, ReviewQueryService, ReportReviewService. DTO로만 응답하며 storageKey 비공개.

- R06 제출: AssignmentMutationAccess로 Task·Assignment 잠금을 먼저 획득하고 제출 권한·assignmentVersion 일치 확인, REJECTED일 때 최신 보고 REJECTED 확인, 첨부 ID 순서 잠금, 같은 회사/배정/업로더 및 만료 전 STAGED 확인 → 새 회차, 첨부 연결, IN_REVIEW, flush/commit. 중복 전송은 상태/버전으로 거부.
- R08 검토: Task·Assignment → Report 순서로 잠금 획득, 검토 권한, 최신 SUBMITTED 및 IN_REVIEW, Report version과 Assignment version 계약 확인. 검토 목록과 count에 동일한 범위 필터 적용. 승인/반려 후 알림은 커밋 이후 별도 처리; NTF API 01/02 및 event_key 중복 방지는 담당 3과 협의.
- MockMvc 9 API, ProblemDetail/CSRF/REST Docs, FileValidator/LocalFileStorage 단위 테스트, Testcontainers 동시성·롤백, 실제 JWT 연동은 별도 검증. 운영 인증 우회 금지.

## RPT-API-05~07 구현 및 테스트 결과

관련 Issue: #93. 2026-12-15 구현 당시 신규 조회 테스트 28개
(응답 DTO 6개, Service 12개, Controller 10개)와
보고 도메인 전체 테스트 200개가 통과했다.

현재 구현에서는 ReportQueryAccessAdapter를 통해 실제 인증과
조직 및 업무 배정 권한을 연동한다.

- 페이지 기본값: page=0, size=20.
- 허용 페이지 크기: 1~100.
- 이력 조회: revisionNo DESC.
- 검토 대기 목록: 최신 SUBMITTED, submittedAt ASC, id ASC.
- 직원은 접근 가능한 배정의 본인 작성 보고만 조회한다.
- 허용된 관리자는 해당 배정의 전체 보고 이력을 조회한다.
- 본인이 작성한 보고서는 검토 대기 목록에서 제외한다.
- 목록과 countQuery의 필터 조건을 일치시킨다.
- `app.report.query.enabled`에 따라 조회 API를 활성화한다.

### T07 연동 인수 테스트 결과

- [x] 실제 AssignmentMutationAccess를 이용한 Task 및 배정 잠금.
- [x] Report·Attachment·Assignment의 동일 트랜잭션 처리.
- [x] 중복 제출 시 한 요청만 성공하고 회차 중복 방지.
- [x] 동시 승인·반려 시 한 요청만 성공.
- [x] 오래된 assignmentVersion 및 Report version 거부.
- [x] 타 회사 및 허용 범위 밖 Report 접근 거부.
- [x] 외부 트랜잭션 롤백 시 상태·version·회차 복원.
- [x] 첨부파일 연결 이후 삭제 및 재사용 거부.
- [x] 만료된 STAGED 첨부 정리 및 동시 정리 정합성 검증.
- [ ] 실제 브라우저를 이용한 프론트엔드 E2E 검증.
- [ ] 파일 삭제 실패에 대한 영속적인 재시도 및 고아 파일 대조.
- [ ] 알림 발송 및 중복 방지 계약 구현·검증.

담당자 변경 후 기존 담당자 제출 거부 및 담당자 변경과 제출의
경합은 Task 통합 테스트에서 검증되었다.
모든 Report HTTP 경합 패턴이 검증되었다는 의미는 아니다.


## PR #148 머지 후 통합 구현 계약

이 절은 `fix/report-post-merge`의 검증된 구현 상태를 기록한다.
앞선 R01 후보 계약이나 역사적 검증 결과와 다른 경우
이 절의 실제 구현 설명을 우선 적용한다.

### 실제 인증 및 접근 연동

ReportActorResolver는 Spring Security의 인증된 AuthenticatedUser와
TENANT scope를 확인하고 AssignmentActorResolver를 재사용한다.

ReportAssignmentAuthorization은 제출자의 직원·담당자 관계와
EXECUTE_TASK, 관리자의 REVIEW_TASK 및 배정 접근 범위를 검사한다.

ReportSubmissionAccessAdapter, ReportReviewAccessAdapter,
ReportQueryAccessAdapter는 실제 Task 및 Organization 계약을 사용한다.
사용자 요청에서 tenantId, userId 또는 역할을 별도로 신뢰하지 않는다.

기존 단일 ReportAssignmentAccessAdapter를 별도로 추가하지 않는다.

검토는 본사 관리자 또는 허용된 지점 관리자에게 허용한다.
본인이 작성한 보고는 직접 승인하거나 반려할 수 없다.
운영 환경에서 인증 우회나 permitAll을 허용하지 않는다.

### 제출 및 검토 요청

- 제출: memo, attachmentIds, assignmentVersion.
- 승인: Report version.
- 반려: reason, Report version.
- 제출의 assignmentVersion과 검토의 Report version은 독립적이다.
- 제출 컨텍스트의 회사·사용자·배정·상태·version을 검증한다.
- 첨부파일은 같은 회사·배정·업로더에 속해야 한다.
- STAGED, reportId 없음, expiresAt 존재 및 만료 전 조건을 확인한다.
- 모든 첨부파일 검증이 끝나기 전에는 보고서를 저장하지 않는다.
- 상태 전이 예외는 성공 응답으로 변환하지 않는다.

### 첨부파일 저장 및 제한

| 항목 | 현재 구현 |
|---|---|
| 파일 형식 | JPEG, PNG |
| 보고당 첨부 | 1~3개 |
| 파일 크기 | 최대 5MiB |
| 이미지 가로·세로 크기 | 각각 최대 8192픽셀 |
| 총 픽셀 수 | 최대 25,000,000 |
| 임시 보존 기간 | 기본 24시간 |
| 저장소 구현 | LocalFileStorage |
| Docker 저장 경로 | /app/report-storage |
| Docker named volume | report_storage |
| 컨테이너 UID/GID | 10001:10001 |
| Spring multipart 전송 제한 | 파일 및 요청 각각 6MiB |
| Nginx 업로드 경로 제한 | 6MiB |

업로드 요청의 multipart 필드명은 `file`이다.
서버 생성 UUID 저장 키와 실제 저장 경로는 외부에 공개하지 않는다.

사진 조회는 인증 및 접근 권한 검사 후 바이너리로 반환하며,
Cache-Control private/no-store 및 X-Content-Type-Options nosniff를 사용한다.

업로드는 사전 권한 확인 및 파일 저장 이후 짧은 DB 트랜잭션으로
Task와 배정을 잠그고 권한·상태를 재확인한다.

DB 저장 시도 전 실패 또는 확인된 롤백에서는 파일 삭제 보상을
시도한다. 커밋 결과가 불명확하면 정상 파일 손실을 방지하기 위해
파일을 보존하고 대조에 필요한 로그를 기록한다.

사용자 삭제는 업로더 본인의 STAGED 파일에 한하며,
ATTACHED 파일은 삭제할 수 없다.

### 기능 활성화 설정

| 설정 | 기본 Spring 설정 | Docker Compose |
|---|---|---|
| app.report.submit.enabled | false | REPORT_ENABLED |
| app.report.review.enabled | false | REPORT_ENABLED |
| app.report.query.enabled | false | REPORT_ENABLED |
| app.report.attachment.enabled | false | REPORT_ENABLED |
| app.report.cleanup.enabled | false | false |

Docker Compose의 REPORT_ENABLED는 기본 true이다.
일반 Spring 실행에서는 Report 기능을 사용하려면
필요한 기능 플래그와 저장 경로를 명시적으로 설정해야 한다.

APP_REPORT_STORAGE_ROOT는 Compose에서 /app/report-storage를 사용한다.
report_storage Volume은 DB Volume과 별도로 보존한다.

### 만료 첨부파일 Cleanup

AssignmentAttachmentCleanupAccess는 신뢰된 내부 배치 작업만
사용하는 잠금 전용 계약이다. 외부 HTTP API를 추가하지 않는다.

사용자 인증을 대신하거나 사용자 권한을 부여하는 인터페이스가 아니다.
양수 tenantId와 assignmentId 및 기존 쓰기 트랜잭션을 요구한다.
Task와 Assignment를 tenant 조건으로 잠그고 관계를 재확인한다.
Assignment의 상태나 version을 변경하지 않는다.

ReportAttachmentCleanupAccessAdapter가 이 계약을 이용한다.

AttachmentCleanupJob은 외부 트랜잭션 없이 시작한다.

1. 만료된 STAGED 후보를 최대 100개 조회한다.
2. 각 후보를 독립적인 DB 트랜잭션으로 처리한다.
3. Task → TaskAssignment → ReportAttachment 순서로 잠근다.
4. 회사·배정·STAGED·reportId 없음·만료 여부를 다시 확인한다.
5. 첨부 메타데이터 삭제 및 flush를 실행한다.
6. 실제 DB 커밋 성공이 확인된 경우에만 물리 파일을 삭제한다.
7. 이미 삭제되었거나 상태가 변경된 후보는 건너뛴다.

정리 결과는 scanned, deleted, skipped, failed로 기록한다.

AttachmentCleanupSchedulingConfiguration은
app.report.cleanup.enabled=true인 경우에만 스케줄러를 등록한다.

- app.report.cleanup.initial-delay: 기본 PT1H.
- app.report.cleanup.fixed-delay: 기본 PT1H.

자동 Cleanup은 기본 Spring 설정과 Compose 모두에서 비활성화한다.
파일 삭제 실패의 영속적인 재시도, 고아 파일 대조,
프로세스 중단 복구 및 다중 인스턴스 운영 정책은 별도 과제이다.

### 통합 검증 결과

| 검증 항목 | 결과 |
|---|---|
| Task 전체 테스트 | 157/157 |
| Report 전체 테스트 | 344/344 |
| Task·Report 합계 | 501/501 |
| ReportWorkflowApiIntegrationTest | 17/17 |
| ReportApiActivationIntegrationTest | 3/3 |
| AttachmentCleanupSchedulingConfigurationTest | 2/2 |
| AssignmentTransitionServiceIntegrationTest | 35/35 |

실제 Spring Bean, MySQL·Redis Testcontainers, 로그인, 회사 선택,
JWT 및 MockMvc를 이용하여 핵심 보고 흐름을 검증했다.

Docker 이미지 빌드, 비루트 저장소 접근, 신규 Volume 영속성,
Compose 기능 활성화 및 Nginx 구문을 검증했다.

실제 브라우저 E2E와 외부 운영 서버 배포 검증을 완료했다는 의미는 아니다.
전체 Backend 회귀 테스트는 최종 검증 단계에서 별도로 수행한다.

ReportHistoryAccess 및 배포된 Task의 취소 확장,
알림 발송 연동은 현재 완료 범위에 포함하지 않는다.
