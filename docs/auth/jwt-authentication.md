# JWT認証・ログイン会員情報取得API設計・実装ガイド

> Issue #116対応：PrincipalとScope認可を更新した。第8章はIssue #64時点のローカル計測記録である。

- プロジェクト: Tsunagu-Work
- 関連Issue: [#64](https://github.com/sisa-it-1/sisa_final_project/issues/64)
- 前提: Issue #56、#60、#62
- 状態: 実装仕様・ローカルテスト計測記録（PR CIとは区別）

## 1. 目的と範囲

JWT Access TokenによるStateless HTTP認証を提供し、現在ログイン中の会員情報を取得する。既存のJWT・Localログイン・MySQL永続化基盤・共通エラー処理を再利用する。新規Flyway Migrationやライブラリは追加しない。

## 2. API仕様

```http
GET /api/auth/me
Authorization: Bearer <access-token>
```

Bodyなし、CSRF不要、認証必須。HTTP 200、`application/json`、`Cache-Control: no-store`。

```json
{
  "userId": 1,
  "email": "user@example.com",
  "displayName": "テストユーザー",
  "status": "ACTIVE"
}
```

Responseは従来の4フィールドに限定し、scope・tenantId・sidを追加しない。Password、Hash、Token、jti、認証内部情報および業務権限は返さない。リクエスト指定の会員IDを認証情報として信頼しない。

## 3. クラス構成

| クラス | 役割 |
| --- | --- |
| AuthenticatedUser | 不変Record、ACTIVE会員情報と検証済みTenantContext、toStringはREDACTED |
| AuthScope / TenantContext | ACCOUNT / TENANTと会社IDの不変契約 |
| BearerTokenResolver | Authorization HeaderからJWTを抽出 |
| AuthenticatedUserService | 読み取り専用Transactionで会員状態を確認 |
| JwtAuthenticationFilter | JWT検証・認証情報登録・Context解放 |
| PublicApiEndpoints | 公開APIのMethod・Path Matcher共通化 |
| SecurityConfig | Filter順序・Stateless・二重登録防止・Scope AuthorizationManager |
| AuthController | 認証PrincipalをMeResponseに変換 |
| MeResponse | 4項目のAPI Response Record |

## 4. 認証処理フロー

```mermaid
flowchart TD
  A[HTTP Request] --> B[AuthRateLimitFilter]
  B --> C[CsrfFilter]
  C --> D{公開APIか}
  D -->|Yes| H[AuthorizationFilter]
  D -->|No| E[BearerTokenResolver]
  E -->|Tokenなし| H
  E -->|Tokenあり| F[JwtTokenProvider]
  F --> G[AuthenticatedUserService / MySQL]
  G --> K[JWTとDBの会員ID照合・Tenant Context結合]
  K --> I[SecurityContext]
  I --> H
  H --> J[Controller]
  J --> L[MembershipAccess / Domain Service]
```

Filter内の認証失敗時は共通エラー応答を返し、後続処理を実行しない。Controller等の後続例外はJWTエラーに変換しない。認証成功後はfinallyでContextを解放する。Sessionへ認証情報を保存しない。

### 4.1 Bearer Tokenの取得・検証

Authorization Headerのみを使用する。Schemeは大文字・小文字を区別せず、複数ASCII Spaceを許容する。複数Header、不正形式、空Token、Header 8192文字超・Token 4096文字超、JWT Compact形式以外を拒否する。Cookie、Query、Body、独自Headerは取得元としない。

既存のHS256署名、Issuer、Audience、Subject、jti、発行・有効期限、Clock Skew、Token用途の検証を維持し、scope・sid・tenant_idの整合性を検証する。JWT原文はCredentialsに保持しない。

### 4.2 現在の会員状態確認

MySQLをリクエストごとに参照する。会員の存在、ACTIVE、emailVerifiedAtの非nullを必須とする。PENDING、SUSPENDED、削除済み会員は拒否する。LocalCredentialの存在は条件としない。同一リクエスト内でControllerは再取得しない。

### 4.3 SecurityContextおよび業務認可

検証済みJWTの会員IDとDBの会員IDを照合し、DB会員情報とJWTのTenantContextを結合する。不一致は内部契約違反として扱う。AuthenticationのPrincipalはAuthenticatedUser、Credentialsはnull、Authoritiesは空Listとする。Scopeは業務権限を付与しない。

```java
@AuthenticationPrincipal AuthenticatedUser principal
```

```java
Long userId = principal.userId();
```

会社単位の業務Controllerは `principal.requireTenantId()` で現在の会社IDを取得し、`MembershipAccess` とDomain Serviceで現在の所属・役割・操作権限を検証する。Header、Query、Bodyの会社IDで認証コンテキストを上書きしない。

`AuthenticatedUser` は `scope()`、`tenantId()`、`requireTenantId()`、`requireAccountScope()`、`tenantContext()` を提供する。ACCOUNTのtenantIdはnull、TENANTは正のLong。Scope不一致はAccessDeniedException（認証済みリクエストでは403）となる。

### 4.4 ScopeによるAPIアクセス制御

AuthorizationManagerはAuthoritiesではなくPrincipalのscopeを検証する。

| API | ACCOUNT | TENANT |
| --- | --- | --- |
| GET /api/auth/me | 許可 | 許可 |
| GET /api/tenants/me | 許可 | 許可 |
| POST /api/tenants | 許可 | 拒否 |
| POST /api/invitations/accept | 許可 | 許可 |
| POST /api/auth/tenant-context | 許可 | 許可 |
| DELETE /api/auth/tenant-context | 許可 | 許可 |
| GET /api/tenants/current | 拒否 | 許可 |
| PATCH /api/tenants/current | 拒否 | 許可 |
| その他の保護対象 /api/** | 拒否 | 許可 |

会社選択・切替・解除はIssue #134で実装済み（Bearer、Refresh Cookie、CSRF必須）。`/api/tenants/me`・`/api/tenants/current`のControllerはこの基準では未実装で、実際の`/api/organizations/me/memberships`はACCOUNTで403となる。招待受諾パスは組織担当者との最終確認が必要である。公開APIは従来通りpermitAll、API以外はauthenticated。未認証・不正JWTは401、Scope不足は403。CSRFはJWT認証より先に評価されるため、CSRFが必要なリクエストではその失敗が先に403となり得る。

## 5. 公開API・CSRF・Rate Limiting

| Method | Path |
| --- | --- |
| GET | /actuator/health |
| GET | /api/auth/csrf |
| POST | /api/auth/signup |
| POST | /api/auth/verify-email |
| POST | /api/auth/resend-verification-code |
| POST | /api/auth/login |
| POST | /api/auth/refresh（#85） |
| POST | /api/auth/google/challenge（#100） |
| POST | /api/auth/google/login（#100） |
| POST | /api/auth/logout（#92） |

公開APIはJWT Filterの対象外。CSRF・既存Rate Limitingは維持する。`GET /api/auth/me` は保護APIであり、既存認証APIのRate Limiting対象ではない。FilterはSecurityFilterChainのみに登録し、Servlet Containerへの自動登録を無効化する。

## 6. エラー・障害時の動作

| HTTP | Error Code | 条件 |
| --- | --- | --- |
| 401 | SECURITY_UNAUTHORIZED | 認証情報なし |
| 401 | AUTH_ACCESS_TOKEN_INVALID | 不正・期限切れJWT、会員状態不正 |
| 403 | SECURITY_ACCESS_DENIED | 共通認可失敗、CSRF失敗 |
| 500 | AUTH_ACCESS_TOKEN_VALIDATION_FAILED | JWT検証内部障害 |
| 500 | COMMON_INTERNAL_SERVER_ERROR | DB・会員取得等の内部障害 |

401ではWWW-Authenticate: Bearerを返す。ProblemDetail形式を再利用する。Redis停止のみでは正常なAccess Token認証は継続可能。MySQL停止時は会員状態を確認できないためFail Closedとする。機密情報をログやエラーに含めない方針とする。

## 7. テスト設計

- 単体・MVC：Principal、Header解析、JWT Filter、Security設定、/meのResponse・Cache-Control、エラー、Session分離。
- 実MySQL・Redis：署名改ざん、期限切れ、Issuer/Audience/Subject/Token用途不正、現在の会員状態、LocalCredential不要、Token取得元制限、認証分離、公開APIとCSRF。
- 実コンテナ障害：Redis停止時200、MySQL停止時500。
- Mailpit連携：会員登録 → メール受信 → 認証 → ACTIVE → ログイン → /me、Refresh TokenのBearer利用拒否。
- 既存認証機能の回帰テスト。

## 8. テスト結果・カバレッジ

Commit `2b23fc5` を基準としたローカルGradle XML集計。Issue #62の1237件から148件増加。Commit 5基準1371件からCommit 6で14件増加。既存SignupIntegrationTestは件数を増やさず検証を拡張した。

| 項目 | 結果 |
| --- | --- |
| Test classes | 77 |
| Total | 1385 |
| Passed | 1385 |
| Failures | 0 |
| Errors | 0 |
| Skipped | 0 |
| 成功率 | 100.00% |
| Issue #62との差 | +148 |

| テストクラス | 成功 / 全体 |
| --- | --- |
| AuthenticatedUserTest | 24 / 24 |
| BearerTokenResolverTest | 49 / 49 |
| AuthenticatedUserServiceTest | 14 / 14 |
| JwtAuthenticationFilterTest | 17 / 17 |
| SecurityConfigTest | 47 / 47 |
| MeControllerTest | 9 / 9 |
| JwtAuthenticationIntegrationTest | 13 / 13 |
| JwtAuthenticationFailureIntegrationTest | 1 / 1 |
| SignupIntegrationTest | 7 / 7 |
| AuthControllerTest | 66 / 66 |
| LoginControllerTest | 14 / 14 |
| CsrfControllerTest | 6 / 6 |
| AuthRateLimitFilterTest | 18 / 18 |
| AuthRateLimitIntegrationTest | 30 / 30 |
| AuthRateLimitRedisFailureIntegrationTest | 1 / 1 |
| LoginIntegrationTest | 18 / 18 |

### 8.1 バックエンド全体

| 項目 | カバー済み | 全体 | 未実行 | カバレッジ |
| --- | --- | --- | --- | --- |
| Instruction | 5408 | 5533 | 125 | 97.74% |
| Branch | 517 | 545 | 28 | 94.86% |
| Line | 1248 | 1280 | 32 | 97.50% |
| Complexity | 544 | 574 | 30 | 94.77% |
| Method | 291 | 293 | 2 | 99.32% |
| Class | 97 | 97 | 0 | 100.00% |

### 8.2 JWT認証関連クラス

| クラス | Instruction | Branch | Line |
| --- | --- | --- | --- |
| AuthenticatedUser | 100.00% | 100.00% | 100.00% |
| BearerTokenResolver | 100.00% | 96.15% | 100.00% |
| JwtAuthenticationFilter | 100.00% | 100.00% | 100.00% |
| SecurityConfig | 100.00% | N/A | 100.00% |
| PublicApiEndpoints | 100.00% | N/A | 100.00% |
| AuthenticatedUserService | 100.00% | 100.00% | 100.00% |
| AuthController | 100.00% | N/A | 100.00% |
| MeResponse | 100.00% | N/A | 100.00% |
| JwtTokenProvider | 100.00% | 100.00% | 100.00% |
| AccessTokenClaimsValidator | 99.47% | 97.73% | 100.00% |

### 8.3 未実行箇所

| ファイル | 行 | 未実行命令 | 未実行分岐 |
| --- | --- | --- | --- |
| BearerTokenResolver.java | 45 | 0 | 1 |
| AccessTokenClaimsValidator.java | 76 | 1 | 1 |

N/Aは対象命令・分岐なしを示す。カバレッジは安全性を保証しない。数値のみを目的としたテスト追加は行わない。

## 9. 開発環境での動作確認

```bash
cd backend
./gradlew spotlessCheck
./gradlew clean build jacocoTestReport
cd ..
docker compose up -d --build mysql redis mailpit backend
curl -i http://localhost:28081/actuator/health
```

デフォルトのBackend直接接続は28081、Nginx経由は28080。CSRF APIで取得したJSON tokenとCookieをログインPOSTへ送信する。発行されたAccess Tokenで/meを呼び出す。Tokenなし・不正Token・Refresh TokenのBearer利用は401、任意userId指定は無視されることを確認する。実Token・Passwordは記録しない。

実際のDocker Compose環境でのAPI確認は開発者による実施確認済み（手動確認の申告。Gradle XMLには含まれない）。

## 10. 制約事項・後続課題

- Issue #67でRefresh Token Rotation、Reuse Detection、Family単位の失効を内部実装済み。公開更新APIはIssue #85で実装済み。ログアウトAPIはIssue #92で実装済み。Family失効は既発行Access Tokenを即時失効させない。
- Access Token自体の即時失効・Blacklistは未実装。会員停止・削除による現在状態での拒否とは区別する。
- Google ID Tokenによる登録・ログインは#100で実装済み。会社選択・切替・解除APIは#134で実装済み。手動アカウント連携、安全な所有権回復等は後続課題。Scope認可は#116で実装済みだが、各業務Controllerの所属・権限連携は個別に検証する。
- 本番HTTPS、Cookie、Origin、ログ、分散攻撃対策を別途確認する。開発・テスト環境での利用を前提とする。

## 11. 関連資料

- [会員・認証API設計書](api-design.md)
- [JWT Access Token設計・実装ガイド](jwt-access-token.md)
- [Localログイン設計・実装ガイド](local-login.md)
- [Refresh Token設計・実装ガイド](refresh-token.md)
- [Security実装](../../backend/src/main/java/com/sisa/global/security/)
- [Authテスト](../../backend/src/test/java/com/sisa/domain/auth/)
- [README](../../README.md)

<!-- issue64-docs:v1 -->

## 12. Issue #67との連携

JWT認証Filterと会員情報取得APIの仕様は変更しない。Redis v2 Family管理はAccess Token認証から独立している。第8章はIssue #64の履歴として保持する。

- [Refresh Token v2設計・実装ガイド](refresh-token-rotation.md)

<!-- issue67-docs:v1 -->

現在の公開更新APIの仕様・検証結果は [Refresh Token更新API設計・実装ガイド](refresh-api.md) を参照する。

<!-- issue85-docs:v1 -->

## 13. Issue #92との連携

POST LogoutをPublicApiEndpointsの公開対象に追加した。
JWT認証Filterは実行せず、Access Tokenを要求しない。

CSRFおよびIP Rate Limitingは維持する。
Spring Security標準のLogout機構は無効のままとする。
GET Logout等を公開対象へ追加しない。

Family失効後も既発行Access Tokenの検証方針は変わらない。
保護APIではJWTおよび現在の会員状態を確認する。

詳細：[ログアウトAPI設計・実装ガイド](logout-api.md)。

<!-- issue92-docs:v1 -->

## Issue #100：Googleログインとの統合

Google Challenge・LoginのPOSTのみを公開APIおよびJWT Filter除外対象に追加する。CSRFは必須であり、GETや手動連携APIを公開しない。Google ID Tokenを業務APIのBearer Tokenとして使用せず、LoginSessionIssuerから発行されたアプリケーションのAccess Tokenを使用する。`GET /api/auth/me` の既存契約は変更しない。

詳細：[Google認証設計・実装ガイド](google-authentication.md)。

<!-- issue100-docs:v1 -->

## Issue #134：認証済みセッションとContext変更

JWT Filterは現在会員のPrincipalと検証済みAuthenticatedSessionを設定する。Context変更ではsid・userId・ContextをRefresh Familyと照合するが、通常業務APIは既発行JWTを即時失効させない。詳細：[会社コンテキストAPI設計・Frontend連携ガイド](tenant-context-api.md)。
