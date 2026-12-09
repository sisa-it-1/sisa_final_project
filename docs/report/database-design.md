# 보고 도메인 DB 설계

> Issue #28 (R01) · [담당 04 상세 개발지시서](https://drive.google.com/file/d/1zpPsSOVu6IjudV8Y2DF2wfij4gA3REpE/view) 반영 · 팀 검토 초안 (구현/테스트 및 합의 완료 아님)

12_09 Database Design v0.1, PART 10–11, 17 기반 검토 초안. V4__create_report_tables.sql은 팀장 배정 및 V2/V3 선행 스키마 확인 후 구현한다. 적용된 SQL은 수정하지 않는다.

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
- 임시 보존 24시간 제안. 연결된 파일과 과거 보고는 삭제하지 않음. 만료 청소/삭제와 제출 간 경합 방지.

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
