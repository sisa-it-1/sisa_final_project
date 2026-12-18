# 会社コンテキストAPI 設計・実装・Frontend連携ガイド

- プロジェクト: Tsunagu-Work
- 関連Issue: [#134](https://github.com/sisa-it-1/sisa_final_project/issues/134)、[#116](https://github.com/sisa-it-1/sisa_final_project/issues/116)
- 実装確認基準: `c952550b3e0f2f930fb0980d78cd9dd97dbb535d`（Commit 5）
- 対象: Backendの公開API、認証状態更新、Redis v3、業務ドメイン連携。Frontend実装・本番検証・PR CIの完了を示すものではない。

## 1. 目的と状態遷移

Local / Googleログインは独立したACCOUNT Familyを発行する。会社選択でTENANT、別会社選択で対象TENANT、会社解除でACCOUNTに戻る。会社解除は所属解除やLogoutとは異なり、所属・店舗所属のDBレコードを変更しない。同一会社の再選択、ACCOUNTからの解除でも毎回Rotationする。対象会社の有効な所属を毎回検証するが、ACCOUNTに戻る際は旧会社の所属を要求しない。会員はACTIVEかつメール認証済みである必要がある。

```mermaid
flowchart LR
    A[ACCOUNT] -->|POST: 会社A| B[TENANT A]
    B -->|POST: 会社B| C[TENANT B]
    C -->|DELETE| A
    B -->|POST: 会社A| B
    A -->|DELETE| A
```

## 2. 公開API

| Method | Path | Scope | 認証情報 | Body | 正常応答 |
| --- | --- | --- | --- | --- | --- |
| POST | `/api/auth/tenant-context` | ACCOUNT / TENANT | Bearer、Refresh Cookie、CSRF | JSON | 200 |
| DELETE | `/api/auth/tenant-context` | ACCOUNT / TENANT | Bearer、Refresh Cookie、CSRF | なし | 200 |

POSTは`Content-Type: application/json`を使用する。Bodyは次の1フィールドだけを持つJSON Objectとする。

```json
{"tenantId":"101"}
```

`tenantId`は正のLong（1〜9223372036854775807）の正規10進文字列。数値型、null、空文字、0、負数、先頭ゼロ、符号、空白、指数表記、範囲外は拒否する。余分なキー・欠落キー・Object以外は不正入力、重複キー・後続JSON・不正JSON・空Bodyは不正JSONとして拒否する。DELETEはBodyを送らない（`{}`や空白のBodyも不可）。クライアント指定の会員IDや役割を信頼しない。

### 2.1 正常応答

選択・切替後の例（値は例示）。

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

解除後の例。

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
  "scope": "ACCOUNT",
  "tenantId": null
}
```

共通の`RefreshResponse`を利用する。`tenantId`はTENANTで文字列、ACCOUNTで明示的なnull（省略しない）。`user.userId`は既存の数値契約を維持する。`expiresIn`はAccess Tokenの残存整数秒であり、常に900とは限らない。`Cache-Control: no-store`、新しい`refresh_token`のSet-Cookieを返す。Refresh Token原文をJSONに含めない。`GET /api/auth/me`は既存の4フィールド（userId、email、displayName、status）を維持し、Scopeや会社IDを推測する用途には使わない。

### 2.2 CookieとCSRF

| 項目 | 契約 |
| --- | --- |
| Cookie名 | `refresh_token` |
| HttpOnly | true |
| Secure | 設定に従う（既定true、本番HTTPS必須） |
| SameSite | Lax |
| Path / Domain | `/api/auth` / 未指定 |
| Max-Age | Family絶対期限までの残存整数秒 |

`GET /api/auth/csrf`のJSON `headerName` / `token`を利用し、ブラウザーが保持するCSRF Cookieとともに送る。通常のHeader名は`X-XSRF-TOKEN`。Cookie値とJSON token値はXOR処理により異なり得る。CookieをJavaScriptで読む必要はない。Cookieが欠落・不正形式・重複の場合は拒否する。Token原文・Cookie・秘密情報をログや永続ストレージに保存しない。

## 3. 認証・Rotationの処理順序

1. AuthRateLimitFilterでIP制限を評価する（CSRFより先）。
2. CSRF検証、JWT署名・Claim・現在会員状態検証、ACCOUNT / TENANT Scope認可。
3. Controllerで検証済みAuthenticatedSessionとRefresh Cookieを解決し、Bodyを厳密に検証する。
4. TenantContextAccessValidatorで現在会員と選択先の`MembershipAccess.requireTenant(userId, tenantId)`を検証する。ACCOUNTへの復帰では対象会社検証不要。
5. RefreshTokenServiceとRefreshTokenV3Repositoryが`change-tenant-context-v3.lua`を実行し、CookieのToken、検証済みJWTのsid、userId、現在Contextを照合する。
6. Redisで旧TokenをUSED、新TokenをACTIVE、FamilyのcurrentTokenHash・scope・tenantIdを更新する。
7. 更新後ContextでJWTを発行し、新Cookie・RefreshResponseを組み立てる。発行失敗時は確認済みの新Tokenで同一Familyの失効を試みる。

主要クラス: `TenantContextController`、`TenantContextRequest`、`AuthenticatedSessionResolver`、`TenantContextService`、`TenantContextAccessValidator`、`RefreshTokenService`、`RefreshTokenV3Repository`、`JwtTokenProvider`、`RefreshTokenCookieFactory`。

### 3.1 JWTとRedisの契約

HS256、既定Access Token TTL 15分・Clock Skew 30秒。`sub`は会員ID文字列、`sid`はFamily UUID文字列（維持）、`jti`は新規発行、`scope`はACCOUNT / TENANT。TENANTの`tenant_id`は正規文字列、ACCOUNTではClaimを含めない。issuer/audience/token_use等の既存検証を維持する。

Redis v3の既存NamespaceとRecordを維持する。

```text
auth:refresh-token:v3:{sha256Hash} = familyId|state|issuedAt|expiresAt
auth:refresh-family:v3:{familyId} = userId|familyId|status|currentTokenHash|createdAt|expiresAt|scope|tenantId
```

ACCOUNTのtenantIdは`-`、時刻はepoch milliseconds。Refresh Tokenは32 bytesのSecureRandom、Base64 URL-safe・Paddingなし43文字、原文はRedis/MySQLに保存しない。Familyの絶対期限（既定7日）、createdAt、sidを維持する。KEEPTTL/PXATとPEXPIRETIMEを検証し、通常Refreshは現在のContextを維持する。Luaの原子性は他Redisコマンドとの割込み防止であり、途中エラーの自動RollbackやMySQLとの分散Transactionを保証しない。

### 3.2 拒否と再利用の優先順位

選択先の所属検証が失敗した場合はRotationに到達しない。LuaはJWT sidからFamily Keyを特定し、Cookieが別Familyの場合は対象外Familyを読み取って失効させない。userId・Family一致確認後、同一FamilyのUSED Token再利用は現在Context比較より先にReuse Detectionを実行し、対象FamilyをREVOKEDにする。別Familyへの影響はない。ACTIVE Tokenと旧Context JWTの組合せは409で変更しない。確認済みの候補Hash衝突のみ内部で再試行する。通信エラー等の結果不明な更新は再試行しない。

## 4. エラー応答

共通`application/problem+json`。詳細は[会員・認証API設計書](api-design.md)。エラー時に新Access Token・Refresh Cookieを返さない。フィルタ・Controller・Serviceの順序により複数の不正条件が重なる場合のエラーは先に検出したものとなる。

| HTTP | code | 主な条件 |
| --- | --- | --- |
| 400 | COMMON_MALFORMED_JSON | POSTの不正JSON、重複キー、後続JSON、空Body |
| 400 | COMMON_INVALID_REQUEST | tenantIdの型・形式・範囲、余分なキー、DELETE Body等 |
| 401 | SECURITY_UNAUTHORIZED | Bearer認証情報なし（CSRF通過後） |
| 401 | AUTH_ACCESS_TOKEN_INVALID | 不正・期限切れJWT、無効会員等 |
| 401 | AUTH_REFRESH_TOKEN_INVALID | Cookie不正、Family不一致、期限切れ、失効、Reuse Detection等 |
| 403 | SECURITY_ACCESS_DENIED | CSRF不正、Scope不足等 |
| 403 | ORG_MEMBERSHIP_REQUIRED | 選択先への有効な所属なし。存在しない会社でも所属検証が先ならこの応答 |
| 404 | ORG_NOT_FOUND | 有効な所属に対応する会社が非ACTIVE等 |
| 409 | AUTH_TENANT_CONTEXT_CONFLICT | ACTIVE Familyの現在Contextと検証済みJWTのContext不一致 |
| 415 | COMMON_HTTP_415 | POSTの非対応Content-Type |
| 429 | AUTH_RATE_LIMIT_EXCEEDED | IP制限超過、Retry-After付き |
| 500 | AUTH_TENANT_CONTEXT_OPERATION_FAILED | Context更新・発行等の想定外の失敗 |
| 500 | AUTH_ACCESS_TOKEN_VALIDATION_FAILED / COMMON_INTERNAL_SERVER_ERROR | JWT検証・DB参照等の想定外の内部エラー |
| 503 | AUTH_RATE_LIMIT_UNAVAILABLE | Rate LimitのRedis通信障害 |
| 503 | AUTH_REFRESH_TOKEN_UNAVAILABLE | Refresh管理のRedis通信障害 |

例（detail等は共通エラー契約に従う）。

```json
{"status":409,"code":"AUTH_TENANT_CONTEXT_CONFLICT","detail":"Authentication context has changed."}
```

Rate Limitingは`app.auth.rate-limit.tenant-context.ip`（既定30回/1分）、Endpoint `TENANT_CONTEXT`、Redis Key `auth:rate-limit:ip:tenant-context:{identifierHash}`。POST / DELETEは同一IPのカウンターを共有し、他の認証Endpointとは独立。メール単位制限なし。Redis通信障害はFail Closedで後続処理を実行しない。

## 5. 同時実行・障害時の契約

同じCookieによるContext変更・Refreshが競合すると、通常は一方が200、他方が401となりReuse DetectionでFamilyが失効する。先に200を受けた側の新Refresh Tokenも利用不可になる場合がある。Logoutとの競合は対象Familyの最終失効を保証する設計（通信・補償障害を除く）。JWT/Cookie生成失敗では確認済み新Tokenで補償失効を試みるが、補償自体の失敗もあり得る。成功応答消失やRotation後の通信例外ではCookieとFamilyの状態が不明になり得る。サーバーは無条件再試行しない。実ネットワーク応答消失試験と障害注入試験は区別する。

既発行Access Tokenの即時失効・全端末Logoutは対象外。JWTは期限とClock Skewの範囲内で、現在のDB会員・業務所属・権限を満たせば以前の会社のAPIにも利用可能。A→B→Aの場合は古いAのJWTと現在のA FamilyがContext上再一致し得る。Context比較は世代番号の照合ではなく、最新JWTのみを許可する仕組みではない。

## 6. Frontend連携ガイド（実装指針）

Local / Googleログインの共通ACCOUNT応答から開始し、`accessToken`はメモリ、Refresh TokenはHttpOnly Cookieに委ねる。tenantIdをNumberへ変換しない（JavaScriptの安全整数範囲を超える場合がある）。組織APIのID数値契約との変換は精度喪失のない方式を組織担当と確定する。

1. 会社一覧APIの実装・ACCOUNT許可契約を確認した上で選択画面に進む（現時点の阻害事項は第7章）。
2. 同一タブSingle Flightとタブ間の既存認証排他を共通化し、Refresh / Context変更 / Logoutを同時実行させない。新しい認証Mutationを開始したら古い応答を受理しない世代管理を行う。
3. 現在のBearerとCSRF pair、Cookie付きでPOSTまたはDELETEを送る。ブラウザーの同一Origin経由を基本とし、必要な場合はAxiosの`withCredentials`等のCookie配送設定を確認する。
4. 200の正当な最新応答を受けた場合のみAccess Token、scope、tenantId、userを一体で更新し、タブ間の認証状態を同期する。CookieはブラウザーがSet-Cookieで更新するため、古い応答のCookie適用自体をJSで取り消せない。排他を応答完了まで維持する。
5. 会社変更時は旧会社の進行中の業務Requestを中断または結果を破棄し、旧会社のQuery Cacheと画面状態を無効化する。Query KeyにtenantIdを含める。ACCOUNTでは会社単位APIを呼ばない。Logout開始後は認証更新を停止し、古い応答で状態を復元しない。

| 状況 | Frontend処理方針 |
| --- | --- |
| 400 / 415 | 入力・契約を修正。自動再送しない |
| 401 | エラーcodeで分類。Refresh Cookie/Family失効では認証を破棄し再ログイン。Bearer失効の場合もContext変更の自動再実行は避け、共通排他下で認証回復可否を判断する |
| 403 / 404 | 所属・権限・CSRF等を分類。失敗した会社に状態を切り替えない |
| 409 | JWTとFamilyの不一致。認証処理を停止・同期し、必要なら管理されたRefreshで状態を再取得するか再ログイン。元Requestの無条件再送は禁止 |
| 429 | Retry-Afterを尊重し操作を抑止。自動連続送信しない |
| 500 / 503 / Timeout / 応答消失 | Rotation結果不明の可能性。旧Cookieを前提とする再試行・Axiosの汎用リトライ対象から除外し、必要に応じ再ログイン |

この章はBackendの契約に基づく実装指針であり、Frontendの実装・実ブラウザー・複数端末検証は別Issueで行う。

## 7. Organization・業務連携と既知の阻害事項

`AuthenticatedUser.requireTenantId()`を使用し、Path/Query/Header/Bodyで認証Contextを上書きしない。TaskActorResolver、AssignmentActorResolverのようにPathの会社IDとPrincipalを照合し、現在のMembershipAccess、HQ_ADMIN等の役割、店舗操作権限とRepositoryのtenantId条件を検証する。TENANT Scopeは役割ではない。会社選択後でも所属解除・権限変更時は業務側で拒否する。

| API | Commit 5時点 |
| --- | --- |
| GET `/api/tenants/me` | Security上ACCOUNT/TENANT許可、Controller未実装 |
| GET/PATCH `/api/tenants/current` | Security上TENANT許可、Controller未実装 |
| GET `/api/organizations/me/memberships` | 実装済み。ただしACCOUNT例外に含まれずACCOUNTは403、TENANTで本人の有効所属一覧を取得可能 |
| `/api/tenants/{tenantId}/tasks` | 実Controllerで会社境界と役割を検証 |
| `/api/tenants/{tenantId}/assignments` | 実Controllerで会社境界と所属・役割を検証 |

会社一覧APIのPathとACCOUNT許可設定の不一致は会社選択画面の連携阻害事項である。組織担当と正規Path・応答契約を確定し、Controller/Security/Frontend・現行403を検証したテストを同時に更新する。未実装APIの成功を仮定しない。本Commitは文書のみであり、組織の業務ロジックやSecurityConfigを変更しない。Report/Boardの実Controller連携は実装に合わせ別途検証する。

## 8. テスト・品質確認

Commit 5のローカル計測は実装HEAD `23b22d5b5cee61b47a62c7c6b8e5a43f0a76526e` の未コミットテスト追加状態で実行し、最終検証後に `c952550` としてCommitした。CIや本番計測とは区別する。

| 項目 | 結果 |
| --- | ---: |
| テストクラス | 167 |
| 全テスト / 成功 | 3151 / 3150 |
| 失敗 / エラー / Skip | 0 / 0 / 1 |
| Auth | 2572 / 2572 |
| Global Security | 298 / 298 |
| Organization | 133 / 133 |
| User | 7 / 7 |
| Other | 140 / 141 |
| Issue #134開始時との差 | +405テスト |
| Commit 4との差 | +43テスト、+3クラス |

Skipは既存の`com.sisa.domain.translation.client.AzureTranslationClientIntegrationTest`（Azure実接続）。Commit 5の新規統合テストはすべて成功。

| クラス | 成功 |
| --- | ---: |
| TenantContextApiIntegrationTest | 23/23 |
| TenantContextResilienceIntegrationTest | 12/12 |
| TenantContextDomainIntegrationTest | 8/8 |

| JaCoCo | 全体 | Auth | Global Security |
| --- | ---: | ---: | ---: |
| Instruction | 96.86% | 99.45% | 99.42% |
| Branch | 91.61% | 99.04% | 94.16% |
| Line | 97.22% | 99.24% | 99.04% |
| Complexity | 90.29% | 98.74% | 93.33% |
| Method | 98.07% | 99.53% | 100.00% |
| Class | 99.49% | 100.00% | 100.00% |

Commit 4比で全分母を維持、全体Missed Instruction 478→476、Branch 146→145、Complexity 153→152。他のMissedは維持。実MySQL/Redis、MockMvc、Local/Google共通発行（Google公開鍵取得はテスト代替）、所属検証、Rotation、同時実行、実Redisタイムアウト、Repository/JWT/Cookie障害注入、実Task/Assignmentの会社境界を検証した。実Googleアカウント、本番環境、実ネットワーク応答消失、すべての業務Controllerの検証ではない。JaCoCoはJava Coverageであり、Luaの全分岐やセキュリティの完全性を保証しない。

```bash
cd backend
./gradlew clean test jacocoTestReport spotlessCheck --console=plain
```

Commit 6は文書のみの変更として、テスト数・Skip・Coverage分母と既存結果を維持することを確認する。最終CIおよびmain統合はPRで別途確認する。

## 9. 関連資料

- [会員・認証API設計書](api-design.md)
- [Tenant Context認証基盤・連携ガイド](tenant-context-authentication.md)
- [Refresh API](refresh-api.md)
- [Refresh Token Rotation](refresh-token-rotation.md)
- [Rate Limiting](rate-limiting.md)
- [README](../../README.md)
