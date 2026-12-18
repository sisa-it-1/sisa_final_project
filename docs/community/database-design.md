# 커뮤니티 DB 설계

- 담당: 안진형 (담당자 5)
- 상태: 확정 (2026-12-18, V6 구현 #68)
- 기준 문서: 전체 데이터베이스 설계서 v0.1
- Migration: `V6__create_community_tables.sql` (#68). 팀 결정으로 V3·V4가 머지된 뒤에 머지한다.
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
- 모든 조회에 항상 tenant_id 조건을 함께 쓴다. 다른 회사의 글은 "없는 글"과 같게 다룬다.
- 검색은 이번 범위에서 뺐다 (12/15 팀 결정). 페이지 나누기만 만든다.

## 6. 번역 저장

번역 테이블은 만들지 않고, 사용자가 요청할 때 번역한다.

Redis 캐시는 후순위로 두고, 필요하면 별도 Issue로 진행한다 (12/15 팀 결정). 진행할 경우 키는 아래 형식을 쓴다.

```text
trn:cache:{tenantId}:{kind}:{id}:{version}:{lang}
```

## 7. 동시 수정 (#101, #103, #122)

- 글과 댓글은 version으로 동시 수정을 확인한다. 화면이 보낸 version과 DB의 version이 다르면 409(COM_STATE_CONFLICT)다.
- 수정·삭제할 때는 행을 잠그고(`SELECT ... FOR UPDATE`) 확인한다.
- 댓글을 수정·삭제할 때는 부모 글 → 댓글 순서로 잠근다. 글 삭제와 댓글 수정이 동시에 일어나도 순서가 엇갈리지 않는다.
- 두 사람이 같은 글·댓글을 동시에 수정하면 한 명만 성공하고 다른 한 명은 409가 되는 것을 테스트로 확인했다 (#122).