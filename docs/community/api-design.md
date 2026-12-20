# 커뮤니티·번역 API 설계

- 담당: 안진형 (담당자 5)
- 상태: 확정 (2026-12-18). 13개 API와 번역 호출 제한(9장)은 구현했고 main에 반영했다 (#166, #173, 12/19). 12/20 업무 보고 번역 API(TRN-API-03, 11장)를 추가했다 (#198, #199).
- 기준 문서: 담당 5 개발 지시서 v0.1, 화면 설계서 v0.1, 시스템 아키텍처 설계서 v0.1

> 개발 지시서의 API, 응답, 오류 코드를 따르고, 12/15·12/17·12/18 팀 결정과 실제 구현(Issue #125·#128, PR #127·#131)에 맞췄다.

## 1. API 목록

| ID | 메서드 | 경로 | 기능 | 성공 | 권한 |
|---|---|---|---|---|---|
| COM-API-01 | GET | /api/boards | 게시판 목록 | 200 | READ_BOARD |
| COM-API-02 | GET | /api/boards/{boardId} | 게시판 상세 | 200 | READ_BOARD |
| COM-API-03 | GET | /api/boards/{boardId}/posts | 글 목록 | 200 | READ_BOARD |
| COM-API-04 | POST | /api/boards/{boardId}/posts | 글 작성 | 201 | WRITE_BOARD |
| COM-API-05 | GET | /api/posts/{postId} | 글 상세 | 200 | READ_BOARD |
| COM-API-06 | PATCH | /api/posts/{postId} | 글 수정 | 200 | 작성자 + WRITE_BOARD |
| COM-API-07 | DELETE | /api/posts/{postId} | 글 삭제 | 204 | 작성자 + WRITE_BOARD |
| COM-API-08 | GET | /api/posts/{postId}/comments | 댓글 목록 | 200 | READ_BOARD |
| COM-API-09 | POST | /api/posts/{postId}/comments | 댓글 작성 | 201 | WRITE_BOARD |
| COM-API-10 | PATCH | /api/comments/{commentId} | 댓글 수정 | 200 | 작성자 + WRITE_BOARD |
| COM-API-11 | DELETE | /api/comments/{commentId} | 댓글 삭제 | 204 | 작성자 + WRITE_BOARD |
| TRN-API-01 | POST | /api/posts/{postId}/translations | 글 번역 | 200 | READ_BOARD |
| TRN-API-02 | POST | /api/comments/{commentId}/translations | 댓글 번역 | 200 | READ_BOARD |
| TRN-API-03 | POST | /api/reports/{reportId}/translations | 업무 보고 번역 (메모·반려 사유) | 200 | 보고 상세 조회와 같음 (11장) |

## 2. 공통 규칙

- 모든 API는 로그인과 회사 선택(TENANT Scope)이 필요하다. 회사를 선택하지 않은 토큰(ACCOUNT Scope)은 403이다.
- 회사 ID는 로그인 정보(`AuthenticatedUser.requireTenantId()`)에서 가져온다. 요청의 헤더·본문·쿼리로 받지 않는다.
- POST, PATCH, DELETE는 CSRF 토큰이 필요하다.
- ID는 문자열, version은 숫자, 시각은 UTC로 주고받는다.
- page는 0부터 시작하고 size는 1~100, 기본값은 20이다.
- 수정과 삭제는 version을 함께 보내 동시 수정을 확인한다. version이 없으면 400이다.
- 수정과 삭제는 작성자 본인만 할 수 있다. 관리자도 다른 사람의 글·댓글은 삭제할 수 없다 (12/18 결정).
- 번역 API는 사용자당 분당 5회(글·댓글·업무 보고 번역 합산)로 제한한다 (12/18 결정, #173 구현. 업무 보고 합산은 #198. 9장).

## 3. 요청·응답 예시

### 게시판 목록

`GET /api/boards`

읽을 수 있는 게시판만 배열로 돌려준다. 회사 게시판이 먼저 오고, 소속되지 않은 지점의 게시판은 포함하지 않는다.

```json
[
  { "id": "501", "scope": "TENANT", "branchId": null, "name": "全社掲示板" },
  { "id": "502", "scope": "BRANCH", "branchId": "7", "name": "新宿店" }
]
```

지점 게시판의 name은 지점의 현재 이름이다.

### 글 목록

`GET /api/boards/502/posts?page=0&size=20`

```json
{
  "items": [
    {
      "id": "601",
      "title": "ポスターについて",
      "author": { "id": "2", "displayName": "田中" },
      "commentCount": 1,
      "createdAt": "2026-12-09T01:00:00Z"
    }
  ],
  "page": 0,
  "size": 20,
  "totalElements": 1,
  "totalPages": 1
}
```

새 글이 먼저 온다.

### 글 작성

`POST /api/boards/502/posts`

```json
{
  "title": "ポスターについて",
  "content": "質問があります"
}
```

응답 (201, `Location: /api/posts/601`):

```json
{
  "id": "601",
  "boardId": "502",
  "title": "ポスターについて",
  "content": "質問があります",
  "author": { "id": "2", "displayName": "田中" },
  "commentCount": 0,
  "version": 0,
  "createdAt": "2026-12-09T01:00:00Z",
  "updatedAt": "2026-12-09T01:00:00Z"
}
```

### 글 수정

`PATCH /api/posts/601`

```json
{
  "title": "ポスターについて",
  "content": "交換場所と期限を教えてください",
  "version": 0
}
```

보내지 않은 항목은 그대로 두고, 빈 값은 거부한다. version은 꼭 보낸다.

내용이 바뀌지 않은 수정은 성공(200)으로 처리하지만 version은 그대로다 (12/18, #152 리뷰).

### 글 삭제

`DELETE /api/posts/601?version=1`

### 글 번역

`POST /api/posts/601/translations`

요청:

```json
{
  "targetLanguage": "ko"
}
```

응답:

```json
{
  "postId": "601",
  "sourceVersion": 1,
  "targetLanguage": "ko",
  "translatedTitle": "포스터 질문",
  "translatedContent": "교체 장소를 알려주세요"
}
```

댓글 번역 응답은 commentId, sourceVersion, targetLanguage, translatedContent를 반환한다.

- targetLanguage는 `ko`, `ja`, `en` 중 하나다 (12/15 팀 결정).
- 번역문은 저장하지 않고 요청할 때마다 만든다. 번역 캐시는 이번 범위에서 제외한다 (12/18 결정).
- 읽기 권한(READ_BOARD)을 확인한 뒤에만 번역을 호출한다.
- 원문의 언어를 판정해서 같은 언어면 번역을 생략하는 기능은 이번 범위에서 제외한다 (12/18 결정, 향후 과제). 지금은 같은 언어를 골라도 Azure를 호출한다.

## 4. 입력 제한

| 항목 | 제한 |
|---|---|
| 글 제목 | 1~200자 |
| 글 본문 | 1~10,000자 |
| 댓글 | 1~2,000자 |
| 한 페이지 크기 | 1~100 |
| 번역 호출 | 사용자당 분당 5회 (#173) |

- 제목·본문·댓글은 앞뒤 공백을 지우고 저장한다. 공백만 있는 값은 400이다.
- 길이는 API의 `@Size`와 같이 앞뒤 공백을 지우기 전의 글자 수로 센다. 예: 제목 200자 + 공백 1자는 400 (#150 리뷰, `CommunityContentRuleTest`).

## 5. 오류

| HTTP | code | 상황 |
|---|---|---|
| 400 | COMMON_VALIDATION_FAILED | 빈 제목, 길이 초과, version 없음, page·size 범위 밖 |
| 400 | TRN_LANGUAGE_UNSUPPORTED | 지원하지 않는 언어 |
| 401 | (공통 인증 오류) | 로그인하지 않음 |
| 403 | (공통 보안 오류) | 회사를 선택하지 않음 (ACCOUNT Scope) |
| 403 | ORG_MEMBERSHIP_REQUIRED | 회사 또는 지점에 소속되지 않음 (다른 지점 게시판 포함) |
| 403 | ORG_FORBIDDEN | 소속은 있지만 그 작업의 권한이 없음 |
| 403 | COM_FORBIDDEN | 다른 사람의 글·댓글을 수정·삭제하려고 함 |
| 404 | COM_NOT_FOUND | 없는 글, 삭제된 글, 다른 회사의 글 |
| 404 | ORG_NOT_FOUND | 지점이 없거나 사용 중지됨 |
| 409 | COM_STATE_CONFLICT | 다른 곳에서 먼저 수정·삭제됨 (version 불일치). 수정과 삭제 모두 |
| 429 | TRN_RATE_LIMITED | 번역 호출이 사용자당 분당 5회를 넘음, Azure가 429를 돌려줌 |
| 503 | TRN_PROVIDER_UNAVAILABLE | 번역 서비스 장애, 시간 초과, 키 없음 |
| 503 | TRN_RATE_LIMIT_UNAVAILABLE | 호출 제한을 확인할 수 없음 (Redis 장애). 번역하지 않는다 (Fail-Closed) |

- 다른 회사의 글은 존재 여부를 알 수 없도록 403이 아니라 404로 돌려준다.
- 소속·권한 오류는 MembershipAccess의 ORG_*를 그대로 돌려주고, 커뮤니티 전용 코드로 바꾸지 않는다. 글 자체의 오류, 작성자 권한 위반, 버전 충돌은 COM_*를 쓴다 (12/18 결정).

## 6. 공통 번역 서비스

업무·보고 담당자는 Java에서 아래 기능을 호출한다. 업무 보고 번역(TRN-API-03)이 이 서비스를 쓰는 예다 (11장).

```java
public interface TranslationService {
  TranslationResult translate(String text, String targetLanguage);
}
```

- 패키지: `com.sisa.domain.translation`
- 제공자: Azure Translator 무료 F0, 월 200만 자
- 테스트에서는 FakeTranslationClient를 써서 실제 키와 인터넷 없이 확인한다.
- 원문을 볼 권한이 있는지는 호출하는 쪽에서 먼저 확인한다. 커뮤니티는 READ_BOARD를 확인한 뒤 번역을 호출한다.
- 번역이 실패해도 원문 조회와 업무 기능은 계속 동작해야 한다.
- 비밀번호나 개인정보는 번역 요청에 넣지 않는다.

## 7. 권한 확인 (Issue #125, PR #127)

권한 확인은 장은지 님의 `MembershipAccess`를 사용한다 (`docs/organization/membership-access.md`).

| 게시판 | 확인 | 결과 |
|---|---|---|
| 회사 게시판(TENANT) | `requireTenant(userId, tenantId)` | 회사 직원이면 읽기·쓰기 가능 |
| 지점 게시판(BRANCH) | `requireBranch(userId, tenantId, branchId, READ_BOARD / WRITE_BOARD)` | 그 지점 소속만 가능. 본사 관리자도 지점 소속이 없으면 불가 |

- 확인 순서: version이 있는지(400) → 대상이 있는지(404) → 작성자인지(COM_FORBIDDEN) → 게시판 권한(ORG_*) → version 일치(409)
- 게시판 목록은 게시판마다 READ_BOARD를 확인하고, 실패한 지점 게시판은 목록에서 뺀다.
- 지점을 떠난 사람은 예전에 쓴 자기 글이어도 수정·삭제할 수 없다.
- 관리자의 타인 글·댓글 삭제는 이번 범위에서 제외한다 (12/18 결정).

## 8. 화면 연결 (Issue #139, PR #140)

- 화면은 공통 `protectedApi`로 호출한다. 경로에는 `/api`를 붙이지 않는다 (`/boards`, `/posts/601`).
- 부작용이 없는 GET만 `replay: true`로 보낸다.
- 삭제는 `protectedApi.delete(path, { params: { version } })`로 보낸다 (12/17 결정). 공통 코드의 params 지원은 #174로 main에 반영했다.
- 개발 서버에서 `VITE_COMMUNITY_API_MODE=mock`일 때만 가짜 데이터를 쓴다. 오류가 나도 가짜 데이터로 바꾸지 않는다.
- 커뮤니티 Query Key에 선택한 회사 ID(tenantId)를 넣고, 회사를 바꾸면 이전 회사의 데이터를 보여 주지 않는다 (12/18 결정, #163 구현).

## 9. 번역 호출 제한 (12/18·12/19 결정, #173 구현)

| 항목 | 내용 |
|---|---|
| 기준 | 로그인한 사용자 1명 |
| 횟수 | 분당 5회 (글·댓글·업무 보고 번역 합산. 업무 보고는 메모와 반려 사유를 함께 번역해도 1회) |
| 위치 | 서버. 화면에서만 막지 않는다 |
| 순서 | 로그인 → 읽기 권한 확인 → 번역할 언어 확인 → 호출 제한 확인 → 번역 |
| 초과 시 | 429 `TRN_RATE_LIMITED`. 원문은 그대로 보인다 |
| Redis 장애 시 | 503 `TRN_RATE_LIMIT_UNAVAILABLE`. 제한을 확인할 수 없으면 번역하지 않는다 |
| 응답 헤더 | `Retry-After`는 보내지 않는다 (12/18 결정) |
| 세지 않는 경우 | 권한이 없는 요청, 지원하지 않는 언어(400 `TRN_LANGUAGE_UNSUPPORTED`) (12/19 결정) |
| 번역 실패 | 호출 제한을 통과한 뒤 번역 서비스가 실패해도 횟수는 되돌리지 않는다 (12/19 결정) |
| 구현 방법 | 번역 전용 `TranslationRateLimiter` (Redis + Lua, 키 `trn:rate-limit:{userId}`, 1분 고정 기간). 인증용 Rate Limiter와 `GlobalExceptionHandler`는 바꾸지 않았다 |

> 이 제한은 한 사람이 너무 많이 호출하는 것을 막는다. Azure 무료 사용량(월 200만 자) 전체를 지켜 주지는 않으므로 사용량은 따로 확인한다.

## 10. 게시판 자동 생성 (Issue #157, PR #159)

게시판을 만드는 공개 API는 없다. 회사·지점을 만들면 게시판이 자동으로 생기고, `GET /api/boards`에 나온다. 자세한 내용은 database-design.md 8장을 본다.

## 11. 업무 보고 번역 (Issue #197, PR #198·#199, 12/20)

업무 보고 상세의 메모와 반려 사유를 번역한다. 공통 번역 서비스(6장)와 번역 호출 제한(9장)을 그대로 쓴다.

`POST /api/reports/701/translations`

요청:

```json
{
  "targetLanguage": "ko"
}
```

응답:

```json
{
  "reportId": "701",
  "sourceVersion": 1,
  "targetLanguage": "ko",
  "translatedMemo": "작업을 마쳤습니다",
  "translatedRejectionReason": "사진을 추가해 주세요"
}
```

- `translatedRejectionReason`은 반려 사유가 없으면(제출·승인 상태) `null`이다.
- `sourceVersion`은 번역한 원문의 보고 version이다. 화면은 지금 보고 있는 보고의 version과 같을 때만 번역문을 보여 준다.
- 번역문은 저장하지 않는다. 번역에 실패해도 보고는 바뀌지 않는다.

| 항목 | 내용 |
|---|---|
| 권한 | 보고 상세 조회(RPT-API-06)와 같다. 본인이 제출한 보고 또는 검토 권한이 있는 지점의 보고만 번역할 수 있다 |
| 순서 | 보고 상세 조회 권한 확인 → 번역할 언어 확인 → 호출 제한 확인 → 메모 번역 → 반려 사유 번역 |
| 호출 횟수 | 메모와 반려 사유를 함께 번역해도 1회로 센다. 권한이 없는 요청과 지원하지 않는 언어는 세지 않는다 |
| 일부 실패 | 메모 번역 뒤 반려 사유 번역이 실패하면 전체를 실패(503)로 돌려준다. 일부만 번역된 응답은 보내지 않는다 |
| 트랜잭션 | 원문은 보고 상세 조회의 읽기 트랜잭션에서 가져오고, 번역은 트랜잭션 밖에서 호출한다 |
| 켜지는 조건 | `app.report.query.enabled=true`일 때만 등록된다 (보고 조회와 같은 조건) |

| HTTP | code | 상황 |
|---|---|---|
| 400 | COMMON_VALIDATION_FAILED | targetLanguage가 비어 있음, 보고 ID가 잘못됨 |
| 400 | TRN_LANGUAGE_UNSUPPORTED | 지원하지 않는 언어 |
| 401 | (공통 인증 오류) | 로그인하지 않음 |
| 403 | (공통 보안 오류) | 회사를 선택하지 않음 (ACCOUNT Scope), CSRF 토큰 없음 |
| 403 | RPT_FORBIDDEN, TASK_ACCESS_DENIED | 같은 회사지만 보고를 볼 권한이 없음 |
| 404 | RPT_NOT_FOUND | 없는 보고, 다른 회사의 보고 |
| 429 | TRN_RATE_LIMITED | 호출 횟수 초과 |
| 503 | TRN_PROVIDER_UNAVAILABLE | 번역 서비스 장애 |
| 503 | TRN_RATE_LIMIT_UNAVAILABLE | 호출 제한을 확인할 수 없음 (Redis 장애). 번역하지 않는다 |

- 테스트: `ReportTranslationServiceTest`, `ReportTranslationControllerTest`, `ReportTranslationApiIntegrationTest` (실제 로그인·회사 선택·CSRF·DB·Redis. 번역만 FakeTranslationClient).
- 화면 연결은 screen-design.md 8장을 본다.