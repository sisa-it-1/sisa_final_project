# 커뮤니티·번역 API 설계

- 담당: 안진형 (담당자 5)
- 상태: 초안 (2026-12-09)
- 기준 문서: 담당 5 개발 지시서 v0.1, 화면 설계서 v0.1, 시스템 아키텍처 설계서 v0.1

> 개발 지시서의 API, 응답, 오류 코드를 따랐다. 전체 API 설계서와 대조한 뒤 확정한다.

## 1. API 목록

| ID | 메서드 | 경로 | 기능 | 성공 |
|---|---|---|---|---|
| COM-API-01 | GET | /api/boards | 게시판 목록 | 200 |
| COM-API-02 | GET | /api/boards/{boardId} | 게시판 상세 | 200 |
| COM-API-03 | GET | /api/boards/{boardId}/posts | 글 목록·검색 | 200 |
| COM-API-04 | POST | /api/boards/{boardId}/posts | 글 작성 | 201 |
| COM-API-05 | GET | /api/posts/{postId} | 글 상세 | 200 |
| COM-API-06 | PATCH | /api/posts/{postId} | 글 수정 | 200 |
| COM-API-07 | DELETE | /api/posts/{postId} | 글 삭제 | 204 |
| COM-API-08 | GET | /api/posts/{postId}/comments | 댓글 목록 | 200 |
| COM-API-09 | POST | /api/posts/{postId}/comments | 댓글 작성 | 201 |
| COM-API-10 | PATCH | /api/comments/{commentId} | 댓글 수정 | 200 |
| COM-API-11 | DELETE | /api/comments/{commentId} | 댓글 삭제 | 204 |
| TRN-API-01 | POST | /api/posts/{postId}/translations | 글 번역 | 200 |
| TRN-API-02 | POST | /api/comments/{commentId}/translations | 댓글 번역 | 200 |

## 2. 공통 규칙

- 모든 API는 로그인과 현재 회사 선택이 필요하다.
- POST, PATCH, DELETE는 CSRF 토큰이 필요하다.
- ID는 문자열, version은 숫자, 시각은 UTC로 주고받는다.
- page는 0부터 시작하고 size는 1~100, 기본값은 20이다.
- 수정과 삭제는 version을 함께 보내 동시 수정을 확인한다.

## 3. 요청·응답 예시

### 글 목록·검색

`GET /api/boards/502/posts?keyword=ポスター&page=0&size=20`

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

### 글 작성

`POST /api/boards/502/posts`

```json
{
  "title": "ポスターについて",
  "content": "質問があります"
}
```

응답 (201):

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

보내지 않은 항목은 그대로 두고, 빈 값은 거부한다.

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

targetLanguage는 `ko`, `ja`, `en` 중 하나다. 팀 문서와 개발 지시서 v0.1에는 ko, ja만 있으므로 en을 추가해야 한다.

## 4. 입력 제한

| 항목 | 제한 |
|---|---|
| 글 제목 | 1~200자 |
| 글 본문 | 1~10,000자 |
| 댓글 | 1~2,000자 |
| 검색어 | 최대 100자 |

## 5. 오류

| HTTP | code | 상황 |
|---|---|---|
| 400 | COMMON_VALIDATION_FAILED | 빈 제목, 길이 초과 |
| 400 | TRN_LANGUAGE_UNSUPPORTED | 지원하지 않는 언어 |
| 401 | (공통 인증 오류) | 로그인하지 않음 |
| 403 | ORG_MEMBERSHIP_REQUIRED | 회사 소속이 없음 |
| 403 | COM_FORBIDDEN | 다른 사람의 글 수정, 소속되지 않은 지점 |
| 404 | COM_NOT_FOUND | 없는 글, 삭제된 글, 다른 회사의 글 |
| 409 | COM_STATE_CONFLICT | 다른 곳에서 먼저 수정됨 |
| 429 | TRN_RATE_LIMITED | 번역 호출 제한 초과 |
| 503 | TRN_PROVIDER_UNAVAILABLE | 번역 서비스 장애, 시간 초과, 키 없음 |

## 6. 공통 번역 서비스

업무·보고 담당자는 Java에서 아래 기능을 호출한다.

```java
public interface TranslationService {
  TranslationResult translate(String text, String targetLanguage);
}
```

- 패키지: `com.sisa.domain.translation`
- 제공자: Azure Translator 무료 F0, 월 200만 자
- 테스트에서는 FakeTranslationClient를 써서 실제 키와 인터넷 없이 확인한다.
- 원문을 볼 권한이 있는지는 호출하는 쪽에서 먼저 확인한다.
- 번역이 실패해도 원문 조회와 업무 기능은 계속 동작해야 한다.
- 비밀번호나 개인정보는 번역 요청에 넣지 않는다.
