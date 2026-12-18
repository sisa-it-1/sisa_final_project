# 커뮤니티 DB 설계

- 담당: 안진형 (담당자 5)
- 상태: 확정 (2026-12-18). V6는 구현했고 리뷰 중이다 (Issue #68). 게시판 자동 생성(8장)과 보완 Migration(9장)은 미완료다.
- 기준 문서: 전체 데이터베이스 설계서 v0.1
- Migration: `V6__create_community_tables.sql` (#68). 팀 결정으로 V3·V4가 머지된 뒤에 머지한다. V3는 main에 머지되었고 (2026-12-18 확인), V4를 기다린다.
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

- 삭제는 행을 지우지 않고 deleted_at에 시각을 넣는다.
- 삭제된 글의 댓글과 번역도 조회할 수 없다.
- 댓글 수는 deleted_at이 NULL인 댓글만 센다.
- 글은 최신순, 댓글은 작성 시간순으로 보여준다.
- 모든 조회에 항상 tenant_id 조건을 함께 쓴다. 다른 회사의 글은 "없는 글"과 같게 다룬다.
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

## 8. 게시판 자동 생성 (12/18 결정, 미완료)

| 시점 | 호출 | 만드는 게시판 |
|---|---|---|
| 회사를 만들 때 | `ensureTenantBoard()` | 회사 전체 게시판 「全社掲示板」 |
| 지점을 만들 때 | `ensureBranchBoard()` | 그 지점의 게시판 (이름은 지점 이름) |

- Controller나 화면이 아니라 백엔드 Service 계층에서 호출한다.
- 회사·지점 생성과 게시판 생성은 같은 트랜잭션에서 처리한다. 게시판 생성이 실패하면 회사·지점 생성도 함께 롤백한다.
- 이미 게시판이 있으면 새로 만들지 않는다. UNIQUE (tenant_id, branch_key)가 마지막 안전장치다.
- 순환 의존이 생기면 조직과 커뮤니티를 잇는 별도의 연동 Service를 만든다.
- 조직 도메인과 커뮤니티 도메인이 모두 main에 머지된 뒤, 별도의 연동 PR로 진행한다.

## 9. 기존 회사·지점 게시판 보완 (12/18 결정, 미완료)

자동 생성이 들어가기 전에 만들어진 회사·지점에는 게시판이 없을 수 있다. V6 이후의 새 Flyway Migration으로 보완한다.

- 게시판이 없는 회사·지점에만 만든다. 이미 있는 게시판은 그대로 둔다.
- 같은 Migration이 여러 번 실행되어도 게시판이 중복으로 생기지 않게 한다.
- V6를 포함해 이미 있는 Migration 파일은 수정하지 않는다.
- 버전 번호는 다른 담당자의 Migration과 겹치지 않도록 확인한 뒤 정한다.
- 사용 중지된 지점도 포함할지는 회사·지점 테이블 구조를 확인한 뒤 정한다.