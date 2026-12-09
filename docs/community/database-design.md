# 커뮤니티 DB 설계

- 담당: 안진형 (담당자 5)
- 상태: 초안 (2026-12-09)
- 기준 문서: 전체 데이터베이스 설계서 v0.1
- Migration 후보: `V6__create_community_tables.sql`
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
- 검색은 제목과 본문을 LIKE로 찾고, 항상 tenant_id 조건을 함께 쓴다.

## 6. 번역 저장

번역 테이블은 만들지 않고, 사용자가 요청할 때 번역한다.

시간이 남으면 Redis에 24시간 저장하는 방식을 추가한다.

```text
trn:cache:{tenantId}:{kind}:{id}:{version}:{lang}
```
