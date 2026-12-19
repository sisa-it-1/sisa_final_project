# 커뮤니티 DB 설계

- 담당: 안진형 (담당자 5)
- 상태: 확정 (2026-12-18). V6와 게시판 자동 생성(8장, Issue #157, PR #159)은 main에 반영했다 (#166, 12/19). 보완 Migration(9장)은 미완료다.
- 기준 문서: 전체 데이터베이스 설계서 v0.1
- Migration: `V6__create_community_tables.sql` (#68, PR #149). V5(알림, #165) 다음에 main에 머지했다 (#166, 10장).
- 선행 조건: V1 회원 테이블, V2 회사·지점·소속 테이블

## 1. 테이블 관계

```text
tenants (회사) ─┬─ boards (게시판) ── posts (게시글) ── comments (댓글)
branches (지점) ┘
```

게시판 하나에 글이 여러 개, 글 하나에 댓글이 여러 개 있다.

## 2. boards (게시판)

| 컬럼 | 타입 | NULL | 설명 |
|---|---|---|---|
| id | BIGINT | N | PK, 자동 증가 |
| tenant_id | BIGINT | N | 회사 ID |
| branch_id | BIGINT | Y | 지점 ID. 회사 전체 게시판이면 NULL |
| scope | VARCHAR(20) | N | TENANT(회사 전체) 또는 BRANCH(지점) |
| name | VARCHAR(100) | N | 게시판 이름 |
| branch_key | BIGINT | N | 생성 컬럼. COALESCE(branch_id, 0) |
| created_at | DATETIME(6) | N | 생성 시각 (UTC) |
| updated_at | DATETIME(6) | N | 수정 시각 (UTC) |

- FK: tenant_id → tenants(id)
- FK: (tenant_id, branch_id) → branches(tenant_id, id)
- UNIQUE: (tenant_id, id)
- UNIQUE: (tenant_id, branch_key). 회사 전체 게시판과 지점 게시판이 중복으로 생기는 것을 막는다.
- CHECK: TENANT이면 branch_id가 NULL, BRANCH이면 branch_id가 필수
- INDEX: (tenant_id, scope)

> MySQL의 UNIQUE는 NULL을 여러 개 허용한다. 그래서 branch_id 대신 NULL을 0으로 바꾼 branch_key로 중복을 막는다. 회사 전체 게시판도 회사마다 1개만 생긴다. 8장의 자동 생성과 9장의 보완 Migration도 이 제약으로 중복을 막는다.

> 전제 (#149): branches.id는 DB가 자동 증가(AUTO_INCREMENT)로 만들고, 애플리케이션은 ID를 직접 넣지 않는다. 자동 증가 값은 1부터 시작하므로 branch_key의 0은 실제 지점 ID와 겹치지 않는다.

## 3. posts (게시글)

| 컬럼 | 타입 | NULL | 설명 |
|---|---|---|---|
| id | BIGINT | N | PK, 자동 증가 |
| tenant_id | BIGINT | N | 회사 ID |
| board_id | BIGINT | N | 게시판 ID |
| author_id | BIGINT | N | 작성자 회원 ID |
| title | VARCHAR(200) | N | 원문 제목 |
| content | TEXT | N | 원문 본문 |
| deleted_at | DATETIME(6) | Y | 삭제 시각. NULL이면 삭제되지 않은 글 |
| created_at | DATETIME(6) | N | 생성 시각 (UTC) |
| updated_at | DATETIME(6) | N | 수정 시각 (UTC) |
| version | BIGINT | N | 동시 수정 충돌 확인용. 기본값 0 |

- FK: (tenant_id, board_id) → boards(tenant_id, id)
- FK: (tenant_id, author_id) → tenant_memberships(tenant_id, user_id)
- UNIQUE: (tenant_id, id)
- INDEX: (tenant_id, board_id, deleted_at, created_at, id)

## 4. comments (댓글)

| 컬럼 | 타입 | NULL | 설명 |
|---|---|---|---|
| id | BIGINT | N | PK, 자동 증가 |
| tenant_id | BIGINT | N | 회사 ID |
| post_id | BIGINT | N | 게시글 ID |
| author_id | BIGINT | N | 작성자 회원 ID |
| content | TEXT | N | 원문 댓글 |
| deleted_at | DATETIME(6) | Y | 삭제 시각. NULL이면 삭제되지 않은 댓글 |
| created_at | DATETIME(6) | N | 생성 시각 (UTC) |
| updated_at | DATETIME(6) | N | 수정 시각 (UTC) |
| version | BIGINT | N | 동시 수정 충돌 확인용. 기본값 0 |

- FK: (tenant_id, post_id) → posts(tenant_id, id)
- FK: (tenant_id, author_id) → tenant_memberships(tenant_id, user_id)
- INDEX: (tenant_id, post_id, deleted_at, created_at, id)

## 5. 규칙

- 삭제는 행을 지우지 않고 deleted_at에 시각(UTC)을 넣는다.
- 삭제된 글의 댓글과 번역도 조회할 수 없다.
- 댓글 수는 deleted_at이 NULL인 댓글만 센다.
- 글은 최신순, 댓글은 작성 시간순으로 보여준다.
- 모든 조회에 항상 tenant_id 조건을 함께 쓴다. 다른 회사의 글은 "없는 글"과 같게 다룬다.
- tenant_id 조건이 없는 `findById`·`findAll`은 쓰지 않는다. `findByTenantIdAnd...`, `findForUpdate(tenantId, id)`처럼 회사 ID를 받는 메서드만 쓴다 (#150 리뷰).
- 검색은 이번 범위에서 뺐다 (12/15 팀 결정). 페이지 나누기만 만든다.

## 6. 번역 저장

번역 테이블은 만들지 않고, 사용자가 요청할 때 번역한다.

번역 결과 캐시(Redis)는 이번 범위에서 제외한다 (12/18 팀 결정). 나중에 진행할 경우 키는 아래 형식을 쓴다.

```text
trn:cache:{tenantId}:{kind}:{id}:{version}:{lang}
```

번역 호출 제한(사용자당 분당 5회)은 api-design.md 9장을 따른다.

## 7. 동시 수정 (#101, #103, #122)

- 글과 댓글은 version으로 동시 수정을 확인한다. 화면이 보낸 version과 DB의 version이 다르면 409(COM_STATE_CONFLICT)다.
- 수정·삭제할 때는 행을 잠그고(`SELECT ... FOR UPDATE`) 확인한다.
- 댓글을 수정·삭제할 때는 부모 글 → 댓글 순서로 잠근다. 글 삭제와 댓글 수정이 동시에 일어나도 순서가 엇갈리지 않는다.
- 두 사람이 같은 글·댓글을 동시에 수정하면 한 명만 성공하고 다른 한 명은 409가 되는 것을 테스트로 확인했다 (#122).
- 수정과 삭제 모두 Service 안에서 flush하고, version 충돌은 commit 때의 500이 아니라 409로 돌려준다 (#152 리뷰).
- version을 보내지 않으면 행을 잠그기 전에 400(COMMON_VALIDATION_FAILED)으로 거절한다 (#152 리뷰).
- 내용이 바뀌지 않은 수정은 version을 올리지 않는다 (#152 리뷰, 팀장 승인).
- 같은 글을 동시에 수정·삭제하면 한쪽만 성공하고, 다른 쪽은 409 또는 404가 되는 것을 테스트로 확인했다 (#152 리뷰).

## 8. 게시판 자동 생성 (Issue #157, PR #159 → #156 브랜치에 머지)

| 시점 | 이벤트 (#142) | 호출 | 만드는 게시판 |
|---|---|---|---|
| 회사를 만들 때 | `TenantCreatedEvent` | `ensureTenantBoard()` | 회사 전체 게시판 「全社掲示板」 |
| 지점을 만들 때 | `BranchCreatedEvent` | `ensureBranchBoard()` | 그 지점의 게시판 (이름은 지점 이름) |

- 커뮤니티의 `BoardCreationListener`(`com.sisa.domain.community.event`)가 조직 도메인의 생성 이벤트를 받는다. 조직 도메인의 본체 코드는 바꾸지 않는다.
- 동기 `@EventListener`라서 회사·지점 생성과 같은 트랜잭션에서 실행된다. 게시판 생성이 실패하면 회사·소속·지점 생성도 함께 롤백된다.
- 게시판은 `INSERT ... ON DUPLICATE KEY UPDATE id = id`(`BoardRepository.insertIfAbsent`)로 만든다. 이미 있으면 아무것도 바꾸지 않고, 동시에 호출되어도 1개만 생긴다 (#151 리뷰, `BoardServiceConcurrencyTest`).
- 테스트 (`BoardCreationListenerTest`)
  - 회사 생성 → 全社掲示板, 지점 생성 → 지점 이름의 게시판
  - 게시판 생성 실패 → 회사·소속이 남지 않음, 지점과 그 지점의 게시판이 남지 않음
  - 실패를 만드는 Spy 설정이 다음 테스트에 남지 않음 (`MockReset.AFTER`, 실행 순서 고정으로 확인)
- 조직 도메인 테스트 3개(`TenantServiceIntegrationTest`, `BranchServiceConcurrencyIntegrationTest`, `OrganizationCreationEventIntegrationTest`)는 테스트가 만든 데이터를 지울 때 게시판을 먼저 지우도록 정리 줄만 추가했다 (+6줄, 검증 로직 변경 없음, 팀장 승인).

## 9. 기존 회사·지점 게시판 보완 (12/18 결정, 미완료)

자동 생성이 들어가기 전에 만들어진 회사·지점에는 게시판이 없을 수 있다. V6 이후의 새 Flyway Migration으로 보완한다.

- 게시판이 없는 회사·지점에만 만든다. 이미 있는 게시판은 그대로 둔다.
- 같은 Migration이 여러 번 실행되어도 게시판이 중복으로 생기지 않게 한다.
- V6를 포함해 이미 있는 Migration 파일은 수정하지 않는다.
- 버전 번호는 V7 이후에서 팀장 승인을 받아 정한다 (10장).
- 사용 중지된 지점도 포함할지는 회사·지점 테이블 구조를 확인한 뒤 정한다.
- 배포 환경을 빈 DB에서 시작하면 모든 회사·지점이 #159 이후에 만들어지므로 필요 없을 수 있다. 필요 여부는 통합 후 팀장과 정한다.

## 10. Migration 버전과 머지 순서 (12/18 결정)

| 버전 | 담당 | 내용 |
|---|---|---|
| V1 | 김지훈 | 회원·인증 |
| V2 | 장은지 | 회사·지점·소속·초대 |
| V3 | 정원준 | 업무 지시·할당 |
| V4 | 문재혁 | 업무 보고·승인 |
| V5 | 정원준 | 알림 |
| V6 | 안진형 | 게시판·커뮤니티 |
| V7 이후 | 팀장 승인 후 배정 | 추가 기능 |

- 12/11 배정표에서는 V5가 게시판이었지만, 실제 브랜치 상태(알림 V5, 게시판 V6)를 우선해 위와 같이 확정했다 (B안). 이미 만든 Migration 파일의 이름과 내용은 바꾸지 않는다.
- `outOfOrder=false`를 유지한다. 그래서 main에는 V5(알림)를 먼저 머지하고, 그다음 V6(게시판)를 머지한다. V6가 적용된 DB에 V5를 나중에 넣을 수 없다.
- 게시판 PR은 스택 구조다 (#149 → #150 → … → #156). #150·#152 리뷰 수정과 자동 생성(#159, 12/18 #156 브랜치에 머지)은 모두 #156에 들어 있으므로, #149부터 #156까지 순서대로 머지하면 모두 반영된다. 실제로는 #166으로 한 번에 main에 통합했다 (12/19).
- 공용 DB와 배포 환경에는 V6를 적용한 적이 없다 (12/18 확인).
- 개인 개발 DB에 V6가 먼저 적용된 경우는 V5·V6가 main에 들어간 뒤 데이터를 백업하고 개인 DB 전체를 초기화해서 V1~V6를 다시 검증한다. `flyway_schema_history`를 직접 고치거나 `outOfOrder=true`를 쓰지 않는다.