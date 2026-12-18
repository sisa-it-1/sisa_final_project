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

메모 1–10000자, 첨부 1–3개(제안), 중복 ID 거부, assignmentVersion 필수. tenantId/제출자 ID는 인증에서만 결정. ASSIGNED/REJECTED만 제출 허용. AssignmentMutationAccess.requireForMutation으로 Task·배정 잠금을 먼저 획득하고, 제출 권한과 클라이언트 assignmentVersion을 검증한 후 새 회차 저장, 같은 업로더·회사·배정의 만료 전 STAGED 파일만 ATTACHED 전환, AssignmentTransitions.transition에 검증된 클라이언트 assignmentVersion을 전달하여 IN_REVIEW. 하나라도 실패하면 DB 변경 롤백.

## 사진

01 multipart file 1개: 배정 접근 및 상태 검사, MIME/실제 파일 검증, JPEG/PNG 5MB/장 제안. 반환 id, assignmentId, status, originalName, contentType, sizeBytes, expiresAt. 저장 키 비공개. FileStorage로 로컬/S3 분리.
02 STAGED 업로더 및 만료 검사, ATTACHED 보고 조회 권한 검사, private/no-store 바이너리.
03 STAGED 업로더만 삭제, ATTACHED 삭제 거부. 외부 저장소 실패 및 고아 파일 정리 정책 필요.

## 조회 및 검토

05 회차 DESC, page=0&size=20. 06 본문·첨부 contentUrl·제출/검토 시각·작성자/검토자·반려 사유·version 반환. 07 branchId 선택, 최신 SUBMITTED만 submittedAt ASC, id ASC, 허용 검토 범위 필터.
08 {"version":0}, 09 {"reason":"位置を修正してください","version":0}; Task·배정 잠금을 먼저 획득한 후 최신 Report를 잠금 조회한다. 검토 권한을 먼저 확인한 후 클라이언트 Report version, 최신 SUBMITTED 및 배정 IN_REVIEW를 검증한다. Report version과 Assignment version은 별개이며, 검증된 Assignment version을 AssignmentTransitions에 전달한다. 보고 상태와 배정 상태는 동일 트랜잭션으로 변경한다. ReviewResponse: id, status, assignmentStatus, reviewedBy, reviewedAt, version, rejectionReason. 반려 사유 1–1000자. 알림은 커밋 후.

## 오류 및 통합

400 COMMON_VALIDATION_FAILED / RPT_FILE_INVALID, 403 RPT_FORBIDDEN, 404 RPT_NOT_FOUND, 409 RPT_STATE_CONFLICT / RPT_ATTACHMENT_CONFLICT, 413 RPT_FILE_TOO_LARGE, 415 RPT_FILE_TYPE_UNSUPPORTED, 503 RPT_STORAGE_UNAVAILABLE. 타 회사 404, 동일 회사 권한 부족 403 제안. 실제 오류 코드·계약은 팀 합의.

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
| AssignmentView | com.sisa.domain.task.api |
| AssignmentActor | com.sisa.domain.task.service |
| TaskAssignmentStatus | com.sisa.domain.task.entity |

### 인터페이스 사용 기준

| 인터페이스 | 용도 | 트랜잭션 |
|---|---|---|
| AssignmentAccess | 상세 및 이력 조회, 조회 권한 확인 | REQUIRED / readOnly |
| AssignmentMutationAccess | 변경 전 Task·Assignment 잠금 및 조회 권한 확인 | MANDATORY |
| AssignmentTransitions | 최종 권한·Version·상태 검증 및 상태 전이 | REQUIRED |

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

<<<<<<< HEAD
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

=======

### T07 연동 인수 테스트 추가 항목

- [ ] 실제 AssignmentMutationAccess Bean을 통한 잠금 획득.
- [ ] Report 저장 실패 시 Assignment 상태 및 version 롤백.
- [ ] Assignment 상태 전이 실패 시 Report·Attachment 메타데이터 롤백.
- [ ] 중복 제출 시 한 요청만 성공하고 회차 중복이 발생하지 않음.
- [ ] 승인·반려 동시 요청 시 한 요청만 성공.
- [ ] 담당자 변경 후 기존 담당자의 제출 거부.
- [ ] 오래된 assignmentVersion 및 Report version 거부.
- [ ] 타 회사 Report·Assignment·Attachment 접근 거부.
- [ ] 권한 없는 사용자에게 상태·version 충돌 정보 노출 방지.
- [ ] 파일 저장소 보상 및 성공적인 커밋 이후 알림 처리.

위 항목은 Report 측 추가 인수 테스트이며,
Task 측 테스트 통과만으로 완료 처리하지 않는다.
>>>>>>> origin/main
