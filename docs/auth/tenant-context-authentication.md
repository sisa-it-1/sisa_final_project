# Tenant Context認証基盤・連携ガイド

- プロジェクト: Tsunagu-Work
- 関連Issue: [#116](https://github.com/sisa-it-1/sisa_final_project/issues/116)、[#134](https://github.com/sisa-it-1/sisa_final_project/issues/134)
- 実装PR: [#124](https://github.com/sisa-it-1/sisa_final_project/pull/124)、[#126](https://github.com/sisa-it-1/sisa_final_project/pull/126)、[#129](https://github.com/sisa-it-1/sisa_final_project/pull/129)
- #116実装確認基準（履歴）: `f0de2e9d8ff650dc381305ecd152559a98de1e4e`
- #134実装確認基準: `c952550b3e0f2f930fb0980d78cd9dd97dbb535d`
- 対象: Backendの認証Scope、JWT、Redis v3、Principal、Scope認可、Refresh / Logoutおよび業務連携

## 1. 目的と責務

会員認証と選択中の会社コンテキストを区別し、組織・業務指示・業務報告・コミュニティの各ドメインへ共通認証契約を提供する。認証は会員の本人性と現在状態を確認し、Scope認可はAPI利用の前提条件を確認する。所属、役割、操作権限、リソースの会社境界はMembershipAccessと各Domain ServiceがDB上の現在状態を検証する。

| Scope | tenantId（Java） | 用途 |
| --- | --- | --- |
| ACCOUNT | null | 会員単位、所属会社一覧、条件付き会社作成 |
| TENANT | 正のLong | 特定会社のコンテキストを必要とする業務API |

ScopeはHQ_ADMIN、MANAGER、STAFF等の役割ではない。TENANTだからといって当該会社の全操作が許可されるわけではない。

## 2. 認証モデルとPrincipal契約

`com.sisa.global.security` の `AuthScope` はACCOUNT / TENANTを定義する。`TenantContext(AuthScope scope, Long tenantId)` は不変Recordで、`account()` と `tenant(Long tenantId)` により整合性を確保する。

`AuthenticatedUser` の公開契約は以下の通り。

```java
Long userId();
String email();
String displayName();
UserStatus status();
AuthScope scope();
Long tenantId();
Long requireTenantId();
void requireAccountScope();
TenantContext tenantContext();
```

既存4引数コンストラクタはACCOUNTを使用する。`requireTenantId()` はTENANTの会社IDを返す。`requireAccountScope()` はACCOUNTを要求する。Scope不一致はAccessDeniedExceptionとなり、認証済みHTTPリクエストでは403となる。

## 3. JWT Access Token

`com.sisa.domain.auth.jwt.AccessTokenContext` はTenantContextとUUIDのsessionIdを保持する。`JwtTokenProvider.issueAccessToken(Long userId, AccessTokenContext context)` で発行し、`VerifiedAccessToken` に検証済みコンテキストを保持する。

| Claim | ACCOUNT | TENANT |
| --- | --- | --- |
| sub | 正のLong会員IDの文字列 | 同左 |
| iss | 設定済みIssuer | 同左 |
| aud | 設定済みAudience | 同左 |
| iat | 発行日時（秒） | 同左 |
| exp | 有効期限（秒） | 同左 |
| jti | 発行ごとの正規UUID | 同左 |
| token_use | access | 同左 |
| scope | ACCOUNT | TENANT |
| sid | Family ID（小文字正規UUID） | 同左 |
| tenant_id | Claimなし | 正のLongの正規文字列 |

ACCOUNTは9 Claim、TENANTは10 Claimを発行する。ACCOUNTにtenant_idが混入した場合（nullを含む）、TENANTに正しいtenant_idがない場合、scope・sidの欠落または不正値、旧形式JWTを拒否する。JWTはHS256、デフォルトTTL 15分、Clock Skew 30秒。署名・Issuer・Audience・時刻・用途の検証を維持する。

JWTは暗号化されない。メール、Password、秘密鍵、店舗ID、会社・店舗の役割や業務権限を格納しない。Access Token原文はMySQL/Redisへ保存しない。sidは同一Refresh Family内で維持し、jtiは発行ごとに異なる。

## 4. Redis Refresh Token v3

`RefreshTokenService` は `RefreshTokenV3Repository` を使用する。旧v1/v2 Repositoryとテストは歴史的実装として保持する。

| Key | Record（区切り文字は縦棒） |
| --- | --- |
| `auth:refresh-token:v3:{tokenHash}` | familyId / state / issuedAt / expiresAt |
| `auth:refresh-family:v3:{familyId}` | userId / familyId / status / currentTokenHash / createdAt / expiresAt / scope / tenantId |

実際のフィールド順序を以下に示す。

```text
familyId|state|issuedAt|expiresAt
userId|familyId|status|currentTokenHash|createdAt|expiresAt|scope|tenantId
```

TokenはSecureRandom 32 bytes、Base64 URL-safe、Paddingなし43文字。KeyにはSHA-256 Hashを使用し、原文はRedis/MySQLに保存しない。Token状態はACTIVE / USED、Family状態はACTIVE / REVOKED。時刻は正規epoch milliseconds。ACCOUNTのtenantIdは `-`、TENANTでは正規の正のLong文字列。

主要型はRefreshTokenV3Codec、RefreshTokenV3FamilyMetadata、VerifiedRefreshTokenV3、RefreshTokenV3RotationResult、RotatedRefreshToken、RefreshTokenLifetimeである。初回ログインごとに独立Familyを作成する。デフォルト絶対TTLは7日。Rotationは既存TokenをUSED、新TokenをACTIVEとしcurrentTokenHashを更新する。通常RefreshではFamilyの絶対期限と認証コンテキストを維持する。会社Context変更では絶対期限を維持しContextを更新する。

`RefreshTokenV3Repository` は `issue-refresh-token-v3.lua`、`find-refresh-token-v3.lua`、`rotate-refresh-token-v3.lua`、`revoke-refresh-family-v3.lua`、`change-tenant-context-v3.lua` を利用する。Luaで原子的に更新し、KEEPTTL・PXATおよびTTL・PEXPIRETIMEを検証する。Strict Rotationを採用しGrace Periodはない。USED TokenをRotationに再利用した場合は対象Familyを失効し、独立Familyには影響しない。Redisの不整合や障害はFail Closed。通信障害・結果不明時の無条件な再試行は禁止する。Luaの原子性は全障害時のRollbackを保証しない。

## 5. Local / Google共通ログイン

Local認証、Google ID Token認証のいずれも会員DB Transaction完了後に `LoginSessionIssuer` を利用する。

```mermaid
flowchart TD
    A[Local / Google認証] --> B[会員DB Transaction完了]
    B --> C[Redis v3 ACCOUNT Family発行]
    C --> D[ACCOUNT JWT発行 sid = Family ID]
    D --> E[Refresh Cookie生成]
    E --> F[LoginResponse 200]
    D -. 失敗 .-> G[Family失効を試行]
    E -. 失敗 .-> G
```

Refresh Tokenを取得した後にJWT・Cookie・応答生成などが失敗した場合は対象Familyの失効を試み、失効補償自体が失敗しても成功応答を返さない。Google認証はChallenge・Nonce・専用RS256検証を維持する。Google ID Tokenを業務APIのBearerとして使用しない。

## 6. Login / Refreshの公開レスポンス

Local / GoogleログインはACCOUNTを発行する。LoginResponseとRefreshResponseは同じ6フィールドを持つ。

```json
{
  "accessToken": "<access-token>",
  "tokenType": "Bearer",
  "expiresIn": 899,
  "user": {
    "userId": 42,
    "email": "user@example.com",
    "displayName": "Sample User",
    "status": "ACTIVE"
  },
  "scope": "ACCOUNT",
  "tenantId": null
}
```

TENANT Refreshのレスポンス例（会社選択APIはIssue #134で実装済み）。

```json
{
  "accessToken": "<new-access-token>",
  "tokenType": "Bearer",
  "expiresIn": 899,
  "user": {
    "userId": 42,
    "email": "user@example.com",
    "displayName": "Sample User",
    "status": "ACTIVE"
  },
  "scope": "TENANT",
  "tenantId": "101"
}
```

Java内部はLong、TENANTのJSON tenantIdは文字列。ACCOUNTのtenantId:nullは省略しない。expiresInは実際の残存整数秒であり固定900ではない。userは従来の4フィールド。Refresh TokenはJSONに含めない。GET `/api/auth/me` は従来通りuserId、email、displayName、statusの4フィールドのみを返し、scope・tenantId・sidを追加しない。

| Refresh Cookie属性 | 値 |
| --- | --- |
| Name | refresh_token |
| HttpOnly | true |
| Secure | デフォルトtrue（ローカルHTTPのみ設定変更可） |
| SameSite | Lax |
| Path | /api/auth |
| Domain | 未指定 |
| Max-Age | Family絶対期限までの残存秒数 |

## 7. RefreshとTENANT所属再検証

POST `/api/auth/refresh` はAccess Token不要、CSRFとRefresh Cookie必須、Body不要。IP Rate Limiting → CSRF → Cookie検証 → Redis v3 Rotation → DB会員状態再確認 → TENANTの場合MembershipAccess.requireTenant → JWT発行 → Cookie生成 → RefreshResponseの順で処理する。

ACCOUNTでは会社所属を再検証しない。TENANTでは `MembershipAccess.requireTenant(userId, tenantId)` を呼び、MEMBERSHIP_REQUIRED / NOT_FOUNDをAUTH_REFRESH_TOKEN_INVALID（401）へ変換する。Rotation後の新Tokenで対象Familyを失効しようとする。内部DB障害・予期しないエラーは所属不正と区別して内部障害として処理し、同様に失効補償を試みる。失敗時は新Access Token・Refresh Cookieを返さず、既存Cookieも自動削除しない。

同一Family ID（sid）、scope、tenantId、絶対期限を維持する。RedisとMySQLを単一分散Transactionとして扱わない。Rotation結果が不明な場合は同じTokenを自動再送しない。

## 8. Logoutと旧セッション移行

POST `/api/auth/logout` はAccess Token・Body不要、CSRF必須。ACCOUNT / TENANTのACTIVE / USED Tokenの対象Familyを失効できる。会社所属の再検証は不要で、所属解除後もセッション終了が可能。独立Familyには影響しない。正常時204とMax-Age=0の削除用Cookie、障害時はFail Closed。既発行Access Tokenの即時失効や外部Googleセッション終了を行わない。

v1/v2セッションは現行基盤で継続利用できないため再ログインが必要。旧Keyは元のTTLで自然失効させ、Redis全体の初期化・一括削除・新旧Backend混在運用は行わない。v2 Refreshは401、v2 Logoutはv3に存在しないTokenとして204とCookie削除を返し、v2 Keyは変更しない。

## 9. Security FilterとScopeアクセス制御

AuthRateLimitFilter → CsrfFilter → JwtAuthenticationFilter → Spring Security AuthorizationFilter → Controller → MembershipAccess / Domain Serviceの順で評価する。公開APIは既存のJWT Filter除外を維持する。

JWT Filterは検証済みJWTの会員IDとTenantContextを取得し、DBでACTIVEかつメール認証済みの会員を確認する。JWTとDBの会員IDが一致しない場合は内部契約違反として処理する。DBの会員情報とJWTのTenantContextを結合したAuthenticatedUserをSecurityContextに登録する。Credentialsはnull、Authoritiesは空List。リクエスト終了時にContextを解放する。AuthorizationManagerはAuthoritiesではなくPrincipalのscopeを評価する。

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

上表はSecurityConfigのScope判定であり、業務権限やControllerの実装完了を意味しない。公開APIのpermitAll・JWT Filter除外は維持し、API以外は従来のauthenticated方針とする。POST / DELETE `/api/auth/tenant-context` はIssue #134で実装済み（Bearer、Refresh Cookie、CSRF必須）。GET `/api/tenants/me` とGET/PATCH `/api/tenants/current` はこの実装基準ではController未実装。実際のGET `/api/organizations/me/memberships` はACCOUNT例外に含まれずACCOUNTでは403となる。組織担当とのPath統一・連携確認が必要。招待受諾パスは組織担当者との最終確認が必要。POST `/api/tenants` の業務条件およびPATCH `/api/tenants/current` の役割確認は組織ドメインで検証する。未認証・不正JWTは401、Scope不足は403。ただしCSRFが先に失敗する場合は403となる。

| HTTP | 主な分類 |
| --- | --- |
| 401 | 未認証、不正・旧形式JWT、無効な会員、Refresh Token / TENANT所属不正 |
| 403 | Scope不足、CSRF失敗、業務権限不足（各処理で判定） |
| 404 | 会社境界外のリソース等（業務側の契約に従う） |
| 429 | Rate Limiting超過 |
| 503 | 認証関連Redis通信障害等 |
| 500 | 内部検証・処理障害 |

Rate LimitingとCSRFは従来の契約を維持する。LocalログインはIP30回/1分、メール5回/5分、Google Challenge / Loginは各IP30回/1分、Refresh / Logoutは各IP60回/1分。これらはデフォルト設定。CSRFが必要なMethodでは有効なCookieとHeaderが必要であり、JWT認証より先に403となり得る。GET `/api/auth/csrf` のJSON token/headerNameを利用し、CookieをJavaScriptで読み取らない。

## 10. 組織・業務ドメイン連携

`com.sisa.domain.organization.access.MembershipAccess` と `BranchAction` の既存公開契約を使用する。

```java
void requireTenant(Long userId, Long tenantId);
void requireBranch(Long userId, Long tenantId, Long branchId, BranchAction action);
```

Controller引数と業務処理への受け渡し例（説明用の抜粋）。

```java
@AuthenticationPrincipal AuthenticatedUser principal
```

```java
Long userId = principal.userId();
Long tenantId = principal.requireTenantId();
// 業務ServiceにuserIdとtenantIdを渡す。
```

業務Serviceで対象リソースの会社境界と必要な操作権限を検証する。例えば会社単位の処理で `membershipAccess.requireTenant(userId, tenantId)`、店舗単位では `membershipAccess.requireBranch(userId, tenantId, branchId, action)` を使用する。actionは対象業務の実際のBranchActionを選ぶ。所属検証を各Controllerに重複実装せず、既存MembershipAccessとDomain Serviceを使用する。

Header、Query、BodyのtenantIdで現在の会社IDを上書きしてはならない。リソース識別子を受け取る場合も認証済みtenantIdとの境界を検証する。A社とB社の両方でHQ_ADMINであっても、A社TENANT JWTでB社の店舗・業務リソースを操作できてはならない。

### 10.1 会社作成・招待受諾

POST `/api/tenants` はACCOUNTのみ。業務条件はACTIVE、メール認証済み、有効な会社所属なしを組織側で検証し、会社と作成者のHQ_ADMIN所属を同一DB Transactionで作成する設計とする。作成・招待受諾時に自動TENANTへ切り替えない。招待受諾パスおよび業務実装の詳細は組織担当者と最終確認する。

### 10.2 会社間分離の確認範囲

PR #129ではテスト専用Controller、実際の署名済みJWT、MembershipAccess、MySQLによりACCOUNT拒否、TENANT許可、他社店舗404、Header/Parameterによる改ざん防止、所属解除・会社非活性化、STAFF権限不足403、HQ_ADMINの許可操作、署名改ざん、SecurityContext分離、Me契約維持を検証した。実際の各業務Controllerの個別連携テストを代替するものではない。

## 11. Frontend連携と同時実行

- Access Tokenはメモリ、Refresh TokenはHttpOnly Cookieに委ねる。Login / Refresh / 会社Context変更のscope・tenantIdを認証状態として扱い、Me APIの4フィールドから会社コンテキストを推測しない。
- ACCOUNTでは会社単位の業務APIを呼ばない。TENANTであっても役割・操作権限を別途扱う。
- 同一タブのSingle Flightに加えて共有Cookieを利用する複数タブの競合を調整し、Refresh / 会社Context変更 / Logoutを共通排他で管理する。厳格なRotationでは正常な競合でもFamilyが失効し得る。
- Logout開始後は新規Refreshを停止し、古い認証応答によって認証状態を復元しない。HTTP応答順序やCookie更新はBackendだけでは制御できない。
- Refresh結果不明時の無条件再送、401/403/429/503/500の無限再試行を行わない。Access Tokenの即時失効は未実装であり、業務APIではDB上の現在所属・権限を確認する。

本章はBackend基準の契約・実装指針であり、Frontendの実装完了状況を示すものではない。

## 12. 検証結果（Issue #116の履歴）

PR #129の実装Commit `c78b1caa94894ff6feb346bedf31ade198c0d201` 時点の記録。GitHub Actions CIや本番検証とは区別する。

| 項目 | 結果 |
| --- | ---: |
| テストクラス | 138 |
| 全テスト | 2651 |
| 成功 | 2650 |
| 失敗 / エラー | 0 / 0 |
| Skip | 1 |
| Issue #116開始時からの増加 | +413 |

Skipは既存の `com.sisa.domain.translation.client.AzureTranslationClientIntegrationTest`。ドメイン別テスト数はAuth 2187、Global Security 278、Organization 128、User 7、Other 51。

| JaCoCo | Auth | Global Security |
| --- | ---: | ---: |
| Instruction | 99.39% | 99.38% |
| Branch | 99.02% | 93.60% |
| Line | 99.15% | 98.97% |
| Complexity | 98.72% | 92.86% |
| Method | 99.50% | 100.00% |
| Class | 100.00% | 100.00% |

実際のCSRF CookieとJSON tokenを使用する統合テストでは、csrf()ヘルパーとCookieCsrfTokenRepositoryの干渉を避け、GET `/api/auth/csrf` から発行された契約を使用する。既存テストの期待値は変更しない。CoverageはLuaの全分岐やセキュリティの完全性を保証しない。

再現コマンド（Repositoryルートから実行）。

```bash
cd backend
./gradlew clean test jacocoTestReport spotlessCheck --console=plain
```

Commit 7の最終測定は同一HEADのPhase 4 Baselineと比較する。文書だけの変更ではテスト数、Skip一覧、ドメイン別集計、Coverageの対象・結果を維持する。上表はCommit 7の実行済み結果ではない。

## 13. 完了範囲と後続Issue

実装済み: Scopeモデル、AccessTokenContext / JWT Claim、Redis v3、共通ACCOUNTログイン、TENANT Refresh所属再検証、Logout、Principal伝播、Scope認可、テスト専用Controllerによる会社間分離の統合検証。

Issue #134で実装済み: POST / DELETE `/api/auth/tenant-context` のController、会社選択・切替・解除に伴う原子的Context更新とRotation、実Task / Assignment Controllerの連携検証。

未実装・未確認: Googleアカウント手動連携、Access Token即時失効、全端末Logout、`/api/tenants/me`・`/api/tenants/current`の実Controller連携、Frontendおよび他の業務Controllerの個別連携。

Issue #134のBackendではuserId・sid・Context整合性、所属検証、原子的Rotation、絶対TTL維持、同時実行・障害を検証済み。古い応答の制御と複数タブ同期はFrontendの実装責務。組織一覧Pathの不一致は未解消。詳細は [会社コンテキストAPI設計・Frontend連携ガイド](tenant-context-api.md)。

## 14. 関連資料

- [会員・認証API設計書](api-design.md)
- [会社コンテキストAPI設計・Frontend連携ガイド](tenant-context-api.md)
- [JWT Access Token設計・実装ガイド](jwt-access-token.md)
- [JWT認証設計・実装ガイド](jwt-authentication.md)
- [Localログイン設計・実装ガイド](local-login.md)
- [Google認証設計・実装ガイド](google-authentication.md)
- [Refresh Token v1履歴](refresh-token.md)
- [Refresh Token Rotation（現行v3・v2履歴）](refresh-token-rotation.md)
- [Refresh Token更新API](refresh-api.md)
- [ログアウトAPI](logout-api.md)
- [Rate Limiting](rate-limiting.md)
- [MembershipAccess共通所属・権限検証](../organization/membership-access.md)
- [Security実装](../../backend/src/main/java/com/sisa/global/security/)
- [Auth実装](../../backend/src/main/java/com/sisa/domain/auth/)
- [README](../../README.md)

## 15. Issue #134の更新と検証記録

Commit 5で全3151件（3150成功、失敗・エラー0、既存Azure実接続Skip 1件）、新規43件を確認した。実行時HEAD `23b22d5` の未コミットテスト追加状態から最終検証後に `c952550` を作成。全体Line 97.22%、Branch 91.61%、Auth Line 99.24%、Branch 99.04%。既存Access Tokenの即時失効は行わない。A→B→AのContext再一致もあり得る。

詳細なAPI契約、組織連携の制約、Frontend排他方針と計測記録は [会社コンテキストAPI設計・Frontend連携ガイド](tenant-context-api.md)。
