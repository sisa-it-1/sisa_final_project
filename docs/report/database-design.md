# 보고 도메인 DB 설계

> Issue #28 (R01) · [담당 04 상세 개발지시서](https://drive.google.com/file/d/1zpPsSOVu6IjudV8Y2DF2wfij4gA3REpE/view) 반영 · 팀 검토 초안 (구현/테스트 및 합의 완료 아님)

12_09 Database Design v0.1, PART 10–11, 17 기반 검토 초안. V4__create_report_tables.sql은 PR #148에서 main에 반영되었다. V2/V3 선행 스키마와 연계하며 적용된 SQL은 수정하지 않는다.

## reports

| 컬럼 | 타입 | NULL/기본값 | 의미 |
|---|---|---|---|
| id | BIGINT | NOT NULL / AUTO_INCREMENT | PK |
| tenant_id | BIGINT | NOT NULL | 회사 |
| assignment_id | BIGINT | NOT NULL | 배정 |
| revision_no | INT | NOT NULL | 제출 회차 |
| submitted_by | BIGINT | NOT NULL | 제출자 userId |
| memo | TEXT | NOT NULL | 보고 메모 |
| status | VARCHAR(20) | NOT NULL / SUBMITTED | SUBMITTED, APPROVED, REJECTED |
| submitted_at | DATETIME(6) | NOT NULL | 제출 시각 UTC |
| reviewed_by | BIGINT | NULL | 검토자 userId |
| reviewed_at | DATETIME(6) | NULL | 검토 시각 UTC |
| rejection_reason | VARCHAR(1000) | NULL | 반려 사유 |
| created_at | DATETIME(6) | NOT NULL | 생성 시각 UTC |
| updated_at | DATETIME(6) | NOT NULL | 수정 시각 UTC |
| version | BIGINT | NOT NULL / 0 | JPA @Version |

- FK (tenant_id, assignment_id) → task_assignments(tenant_id, id)
- FK (tenant_id, submitted_by), FK (tenant_id, reviewed_by) → tenant_memberships(tenant_id, user_id)
- UQ (tenant_id, assignment_id, revision_no); UQ (tenant_id, assignment_id, id)
- IDX (tenant_id, status, submitted_at, id)
- CHECK revision_no > 0; 상태별 검토자/시각/사유 일치: SUBMITTED 모두 NULL, APPROVED 검토자·시각 필수 및 사유 NULL, REJECTED 검토자·시각·비어 있지 않은 사유 필수.

## report_attachments

| 컬럼 | 타입 | NULL/기본값 | 의미 |
|---|---|---|---|
| id | BIGINT | NOT NULL / AUTO_INCREMENT | PK |
| tenant_id | BIGINT | NOT NULL | 회사 |
| assignment_id | BIGINT | NOT NULL | 배정 |
| report_id | BIGINT | NULL | 제출 회차 ID |
| uploaded_by | BIGINT | NOT NULL | 업로더 userId |
| storage_key | VARCHAR(512) | NOT NULL | 서버 생성 키, ASCII/ascii_bin |
| original_name | VARCHAR(255) | NOT NULL | 표시용 파일명 |
| content_type | VARCHAR(100) | NOT NULL | 검사된 MIME |
| size_bytes | BIGINT | NOT NULL | 크기 |
| status | VARCHAR(20) | NOT NULL / STAGED | STAGED, ATTACHED |
| expires_at | DATETIME(6) | NULL | 임시 만료 시각 |
| created_at | DATETIME(6) | NOT NULL | 생성 시각 UTC |
| updated_at | DATETIME(6) | NOT NULL | 수정 시각 UTC |

- FK (tenant_id, assignment_id) → task_assignments(tenant_id,id)
- FK (tenant_id, assignment_id, report_id) → reports(tenant_id, assignment_id, id)
- FK (tenant_id, uploaded_by) → tenant_memberships(tenant_id,user_id)
- UQ(storage_key), IDX(tenant_id,assignment_id,report_id), IDX(status,expires_at)
- CHECK size_bytes > 0. STAGED: report_id NULL, expires_at NOT NULL. ATTACHED: report_id NOT NULL, expires_at NULL.
- 임시 보존 기본 24시간. 연결된 파일과 과거 보고는 삭제하지 않음. 만료 청소/삭제와 제출 간 경합 방지.

## JPA / 무결성

signed BIGINT/Long, UTC LocalDateTime, BaseTimeEntity, Enum STRING 및 VARCHAR 매핑, ddl-auto=validate, FK RESTRICT. 스칼라 ID 또는 LAZY 연관관계 중 하나로 매핑하고 동일 컬럼 이중 쓰기 금지. 배정 잠금 아래 회차 증가·첨부 연결·상태 전이를 원자 처리. 다른 회사/배정 파일의 연결 차단. V2/V3 복합 참조 키와 실제 DDL 검증 후 작성.

## 04번 지시서 보완: Entity·Repository 계약 (R03, 후보)

- Report / ReportStatus: submit(...), approve(reviewer, now), reject(reviewer, reason, now). 최종 검토 후 본문 변경 금지. Report에만 Long @Version.
- ReportAttachment / AttachmentStatus: stage(...), attach(reportId, now), isExpired(now). ATTACHED를 STAGED로 되돌리지 않는다.
- 두 Entity 모두 BaseTimeEntity 상속, protected 기본 생성자, Getter 및 의미 있는 변경 메서드; 전체 Setter 지양. EnumType.STRING + @JdbcTypeCode(SqlTypes.VARCHAR), 상태 ASCII/ascii_bin VARCHAR + CHECK 제안.
- ReportRepository 후보: findByTenantIdAndId, findForUpdate, findLatestByAssignment, existsByTenantIdAndAssignmentId, findHistoryPage.
- ReportAttachmentRepository 후보: findByTenantIdAndId, findAllForUpdate(tenantId, assignmentId, ids), findByTenantIdAndReportId, findExpiredStagedIds(now, limit).
- 잠금 조회는 실제 트랜잭션과 명시적 @Lock(PESSIMISTIC_WRITE) 등으로 구현. 권한 조건을 포함한 ReportQueryRepository projection은 선택 사항.

## 잠금 및 삭제 정책 (합의 전)

Task → 배정 → Report → 첨부 ID 오름차순으로 잠금 순서를 통일한다. 제출/검토/취소/만료 정리 경합에서 순서가 역전되지 않도록 담당 3과 검토한다. 동일 DB 트랜잭션(REQUIRED)에서 상태 전이, REQUIRES_NEW 금지. Report와 첨부 메타데이터에는 파일 바이트 저장 금지. 삭제는 STAGED만 대상이며 DB와 외부 파일 저장소는 단일 ACID 트랜잭션이 아니므로 삭제 실패의 내구성 있는 재시도/고아 객체 대조를 합의한다. 추가 테이블·상태 도입은 승인 후 Migration으로 처리.

## R02/R03 인수 테스트

ReportMigrationTest / ReportPersistenceTest: V1~V4 적용, 교차 회사·배정·회차 FK, 중복 회차 UQ, 상태 CHECK, RESTRICT, 실제 INSERT/UPDATE, Auditing, Report version 증가, Hibernate validate. V2/V3 키 순서 확인 및 팀장 버전 승인 전 V4 적용 금지.

## T07 연동 확정 사항: 동시성 및 트랜잭션

이 절은 PR #137의 Task 구현을 기준으로 확정한 연동 계약이다.
기존 설계의 잠금·version·트랜잭션 후보 설명과 충돌하는 경우
이 절 및 [API 설계](api-design.md)의 확정 계약을 우선 적용한다.

### 잠금 획득 순서

```text
Task
  -> TaskAssignment
    -> Report
      -> ReportAttachment (ID 오름차순)
```

- 모든 변경 대상 조회는 tenantId 조건을 포함한다.
- Report 서비스는 AssignmentMutationAccess.requireForMutation을 먼저 호출한다.
- Task 측에서 부모 Task ID를 스칼라로 조회한다.
- Task와 Assignment의 PESSIMISTIC_WRITE 잠금을 순서대로 획득한다.
- 잠금 이후 부모 Task와 Assignment의 관계를 재확인한다.
- 이후 Report 및 Attachment를 잠금 조회한다.
- 동일 종류의 여러 행은 ID 오름차순으로 잠근다.
- 복수 Task를 변경하는 신규 작업은 전체 잠금 순서를 별도로 설계한다.
- Task 및 Assignment Repository를 Report에서 직접 변경하지 않는다.

### Version 및 회차 정합성

- Assignment version과 Report version은 서로 독립적이다.
- 제출·재제출 요청의 assignmentVersion은 잠금 아래에서 검증한다.
- 클라이언트의 오래된 version을 최신 DB 값으로 교체하지 않는다.
- 승인·반려 요청의 version은 Report 자체의 version이다.
- 검토 요청에 assignmentVersion이 없는 경우 Report version,
  최신 회차, 대상 관계 및 Assignment 상태를 검증한 뒤
  잠금 조회한 Assignment version을 상태 전이에 사용한다.
- 작업별 권한을 확인한 후 version 및 상태 충돌을 판정한다.
- 재제출은 기존 Report 수정이 아니라 새로운 회차 생성으로 처리한다.
- 회차 생성과 첨부 연결은 동일 Assignment 잠금 아래에서 수행한다.
- 기존 DB 제약조건과 version 검증을 함께 유지한다.

### 트랜잭션 경계

| 구성 요소 | 계약 |
|---|---|
| Report 변경 서비스 | 쓰기 가능한 REQUIRED |
| AssignmentMutationAccess | MANDATORY |
| AssignmentTransitions | REQUIRED |
| 관련 DB 변경의 REQUIRES_NEW 분리 | 금지 |

Report, Attachment 메타데이터 및 Assignment 상태 변경은
동일 DB 트랜잭션에 참여해야 한다.

AssignmentTransitions의 saveAndFlush는 커밋이 아니다.
외부 트랜잭션이 실패하면 Assignment 상태와 version을 포함한
관련 DB 변경이 모두 롤백되어야 한다.

변경 대상 Entity를 잠금 획득 전에 동일 영속성 컨텍스트에
미리 로딩하지 않는다. 이미 관리 상태인 Entity의 최신성은
잠금 획득만으로 항상 보장되지 않는다.

### 외부 저장소 및 알림

파일 저장소는 DB 트랜잭션과 동일한 ACID 경계에 포함되지 않는다.
기존 파일 저장소 보상 및 정리 정책을 유지한다.
알림 발송은 성공적인 커밋 이후 처리한다.

### 검증 범위

T07에서 실제 MySQL 8.4 기반 통합 테스트 29개가 통과했다.
Task 상태 전이, version 증가, 동시성, 외부 트랜잭션 참여 및
롤백을 검증했다.

실제 Report 및 Attachment를 포함하는 DB 원자성,
회차 생성 경합, 파일 보상은 Report 측 통합 테스트에서
추가로 검증해야 한다.

본 절은 기존 테이블 구조나 DB Migration을 변경하지 않는다.


## PR #148 통합 구현 및 Cleanup 계약

기존 V4 테이블, FK, UNIQUE, CHECK 및 인덱스를 유지한다.
이번 변경은 새로운 컬럼이나 Migration을 추가하지 않는다.

일반 보고 제출 및 검토에서는 Task → Assignment → Report →
ReportAttachment 순서로 필요한 잠금을 획득한다.

Cleanup은 AssignmentAttachmentCleanupAccess를 사용하여
Task 및 Assignment를 먼저 잠근 뒤 첨부파일을 잠금 조회한다.
일반 사용자의 권한 검사와는 분리된 내부 배치 전용 계약이다.

- 신규 Cleanup 대상은 만료된 STAGED 및 report_id IS NULL 조건이다.
- 잠금 획득 후 tenant_id, assignment_id, 상태와 만료를 재검증한다.
- ATTACHED 첨부 및 과거 보고 회차는 보존한다.
- Cleanup은 Report나 Assignment의 상태와 version을 변경하지 않는다.
- 개별 첨부파일의 DB 삭제 커밋이 확인된 이후 물리 파일을 삭제한다.
- DB 롤백 또는 커밋 결과 불명확 시 파일을 삭제하지 않는다.
- 물리 파일 삭제 실패는 로그에 기록한다.
- 영속적인 삭제 재시도와 고아 파일 대조는 아직 미구현이다.

실제 MySQL 통합 테스트에서 중복 제출, 동시 검토,
제출과 첨부 삭제의 경합, 외부 트랜잭션 롤백,
만료 첨부 정리 및 중복 Cleanup을 검증했다.

자동 Cleanup 기본 설정은 false이다.
자세한 설정과 운영 제한 사항은 [API 설계](api-design.md)를 참조한다.
