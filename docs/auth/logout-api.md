# ログアウトAPI設計・実装ガイド

> Issue #116対応：現在のv3 Family失効を記載する。第14章の計測値はIssue #92当時の履歴であり、現在のv3の計測結果とは区別する。

- プロジェクト: Tsunagu-Work
- 関連Issue: #92
- 実装対象: ログアウトAPI、Refresh Token Family失効、Cookie削除
- 検証基準: Commit `16b5c43`
- テスト実行日: 2026-12-15

## 1. 目的と対象範囲

LocalログインおよびRefresh Token更新によって確立された
認証セッションを安全に終了する。

Refresh Token Cookieから対象Familyを特定し、
Redis v3 Family失効処理を利用する。ACCOUNT / TENANTの両方を対象とし、会社所属の再検証は要求しない。

本Issueでは以下を実装する。

- `POST /api/auth/logout`
- 対象Refresh Token Familyの失効
- Refresh Token Cookieの削除
- Cookie欠落・不正形式・重複・未発行・期限切れ・失効済みへの対応
- CSRF保護およびIP Rate Limiting
- Redis障害時のFail Closed
- 単体・API・MySQL・Redis統合テスト

以下は対象外とする。

- Access Tokenの即時失効およびBlacklist
- 全端末・全Familyの一括失効
- Google OAuth2 / OIDCおよび外部IdPのログアウト
- Frontendのログアウト画面・自動更新・タブ間同期の実装
- 本番環境のデプロイおよび運用検証

## 2. API仕様

| 項目 | 内容 |
| --- | --- |
| Method | POST |
| Path | `/api/auth/logout` |
| Access Token | 不要 |
| Refresh Token Cookie | 任意。存在する場合は対象Familyを特定する |
| CSRF Cookie | 必須 |
| CSRF Header | 必須 |
| Request Body | 不要 |
| 正常応答 | HTTP 204 No Content |
| Cache-Control | no-store |
| Rate Limiting | IP単位60回 / 1分 |
| メール単位の制限 | 対象外 |

Refresh Tokenの取得元は `refresh_token` Cookieのみに限定する。
Authorization Header、Query Parameter、JSON Body、
独自Headerに指定されたRefresh Tokenは使用しない。

Access Tokenが存在しない場合やAuthorization Headerに
不正なJWTが設定されている場合でも、
POST LogoutのJWT認証は実行しない。

ただしCSRF検証およびRate Limitingは必ず実行する。

GET等の他のHTTP Methodを公開APIに追加しない。

### 2.1 リクエスト例

```http
POST /api/auth/logout
Cookie: XSRF-TOKEN=<csrf-cookie>; refresh_token=<opaque-token>
X-XSRF-TOKEN: <GET /api/auth/csrf のJSON token>
```

CSRF HeaderにはCSRF取得APIのJSONに含まれるTokenを利用する。
XOR処理によりCookie値とJSONのToken値は異なる場合があるため、
Cookie値をそのままHeaderへ転記しない。

リクエストBodyおよびAuthorization Headerは不要である。

### 2.2 正常レスポンス

```http
HTTP/1.1 204 No Content
Cache-Control: no-store
Set-Cookie: refresh_token=; Path=/api/auth; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Secure; HttpOnly; SameSite=Lax
```

レスポンスBodyは存在しない。
Access TokenおよびRefresh TokenをJSONで返さない。

上記Cookieは本番向けSecure設定時の例である。
Expiresの表記はHTTPライブラリのシリアライズに従う。

## 3. ログアウト結果の分類

| Refresh Token Cookieの状態 | Family処理 | HTTP | Cookie削除 |
| --- | --- | --- | --- |
| 有効なACTIVE Token | 対象Familyを失効 | 204 | 実行 |
| USED Token | 対象Familyを失効 | 204 | 実行 |
| 失効済みFamily | 状態を維持 | 204 | 実行 |
| 未発行Token | 対象なし | 204 | 実行 |
| 期限切れToken | 対象なし | 204 | 実行 |
| Cookie欠落 | Family処理を省略 | 204 | 実行 |
| 空・不正形式 | Family処理を省略 | 204 | 実行 |
| 同名Cookieの重複 | Family処理を省略 | 204 | 実行 |
| CSRF検証失敗 | Family処理を行わない | 403 | なし |
| Rate Limit超過 | Family処理を行わない | 429 | なし |
| Redis通信障害 | 処理中断・結果不明を含む | 503 | なし |
| 内部処理障害 | 処理中断・結果不明を含む | 500 | なし |

正常終了は識別できた対象Familyの失効または失効不要の判定と
Cookie削除を示す。

Cookieが欠落・不正・重複している場合はFamilyを特定できないため、
全Familyの失効を保証しない。

Cookieの有無にかかわらずIP Rate Limitingは適用する。
Family処理を省略する場合でもRate Limiting用のRedis処理は発生する。

## 4. 処理フロー

```mermaid
sequenceDiagram
    participant C as Client
    participant F as Rate Limit Filter
    participant S as Security / CSRF
    participant A as AuthController
    participant L as LogoutService
    participant R as Redis

    C->>F: POST /api/auth/logout
    F->>R: IP Rate Limiting
    alt Rate Limit超過・基盤障害
        F-->>C: 429 / 503
    else IP制限通過
        F->>S: CSRF検証
        alt CSRF不正
            S-->>C: 403
        else CSRF正常
            S->>A: Logout request
            A->>L: logout(request)
            alt 有効な形式のCookie
                L->>R: revokeRefreshToken
                R-->>L: 失効結果
            else Cookie欠落・不正・重複
                Note over L: Family失効処理を省略
            end
            alt 正常終了
                L-->>A: 削除用Cookie
                A-->>C: 204 + Set-Cookie
            else 処理障害
                L-->>C: 500 / 503（削除Cookieなし）
            end
        end
    end
```

LogoutServiceには `Propagation.NEVER` を設定する。
既存MySQLトランザクション内からの呼び出しを禁止する。

ログアウト時にMySQLの会員情報・認証情報を変更しない。
認証済み会員の取得やAccess Tokenの発行も行わない。

## 5. Redis Family失効

現在のRefresh Token v3データ構造を利用する。

| Key | 内容 |
| --- | --- |
| `auth:refresh-token:v3:{tokenHash}` | Token状態・Family ID・発行時刻・絶対期限 |
| `auth:refresh-family:v3:{familyId}` | 会員ID・Family ID・Family状態・現在Hash・作成時刻・絶対期限・scope・tenantId |

Refresh Token原文は32バイトの乱数をBase64 URL-safe形式に
エンコードした43文字のOpaque Tokenである。

Redisへアクセスする際はSHA-256 Hashを利用する。
Token原文をMySQLやRedisへ保存しない。

既存の `RefreshTokenService.revokeRefreshToken` および
`RefreshTokenV3Repository.revokeFamily` を利用する。

v3 RepositoryのFamily失効用Lua Scriptによって、
対象Familyの状態を原子的にREVOKEDへ変更する。

TokenがUSEDの場合でもFamilyの失効を許可する。
失効処理の前にACTIVE Token専用のverify処理を要求しない。

失効時には以下のデータを維持する。

- Token RecordのACTIVE / USED状態
- Family ID
- 現在Token Hash
- 発行時刻
- Familyの絶対有効期限
- Redisの絶対有効期限
- scopeとtenantId

FamilyをREVOKEDに変更するため、
Token RecordがRedisに残っていても認証・更新には利用できない。

Familyの有効期限はデフォルト7日であり、
RotationおよびLogoutによって延長しない。

別のFamilyは同じ会員に属する場合でも失効しない。

Issue #92では新しいToken用Key・Lua Script・Flyway Migrationを追加せず、既存Rate Limiting Key構造にlogout Endpointを追加した。Issue #116でv3 Namespaceへ切り替えた。v2 TokenでのLogoutはv3に存在しないTokenとして204とCookie削除を返し、v2 Keyは変更しない。会社所属を失った会員も対象Familyを終了できる。

## 6. RefreshとLogoutの並行実行

Strict Rotationを維持し、猶予期間を追加しない。

### 6.1 Logoutが先にFamilyを失効した場合

Refreshは失効済みFamilyの更新を拒否する。
新しいRefresh Tokenを発行しない。

### 6.2 Refreshが先にRotationした場合

旧TokenはUSED、新TokenはACTIVEとなる。
旧TokenによるLogoutでも同一Familyを失効できる。

既にRotationが成功していても、
Logout完了後は新旧両方のRefresh Tokenが利用できない。

ただしRefreshのHTTP応答が遅れて到着し、
削除済みCookieがブラウザー上で再設定される可能性はある。

BackendでFamilyを失効してもブラウザーの応答順序は制御できない。
FrontendはRefreshとLogoutの競合を別途制御する必要がある。

## 7. Refresh Token Cookie削除

発行用Cookieと削除用Cookieで共通のBuilderを利用する。

| 属性 | 値 |
| --- | --- |
| Name | refresh_token |
| Value | 空文字列 |
| Path | /api/auth |
| Domain | 指定しない |
| HttpOnly | true |
| Secure | 既存設定に従う。デフォルトtrue |
| SameSite | Lax |
| Max-Age | 0 |
| Expires | 過去の日時 |

Cookie削除には発行時と同一のName・Path・Domainを使用する。

本番環境ではHTTPSとSecure=trueを必須とする。

開発環境のHTTP利用時のみ、
既存の `AUTH_REFRESH_COOKIE_SECURE=false` を使用できる。

CSRF CookieはLogoutによって削除・Rotationしない。
必要に応じてクライアントがCSRF取得APIを利用する。

## 8. SecurityおよびRate Limiting

公開APIのMethodとPathを `PublicApiEndpoints` で管理する。

`POST /api/auth/logout` をpermitAllおよび
JWT認証Filterの除外対象に追加する。

Spring Security標準Logout処理は無効のままとし、
独自のAuthControllerおよびLogoutServiceで処理する。

IP Rate LimitingはCSRF検証より先に実行する。

```yaml
app:
  auth:
    rate-limit:
      logout:
        ip:
          max-requests: 60
          window: 1m
```

Fixed Window、HMAC-SHA256および信頼Proxyの設定を再利用する。

Redis Key:

`auth:rate-limit:ip:logout:{identifierHash}`

Login・Refresh等のEndpointとは独立したCounterを使用する。
メールアドレス単位のRate Limitingは設定・実行しない。

制限超過時はHTTP 429とRetry-Afterを返す。
Redis通信障害時はFail ClosedとしてHTTP 503を返す。

## 9. エラーレスポンス

エラー形式は既存のRFC 9457 ProblemDetailに従う。

| HTTP | Error Code | 条件 |
| --- | --- | --- |
| 403 | SECURITY_ACCESS_DENIED | CSRF検証失敗 |
| 429 | AUTH_RATE_LIMIT_EXCEEDED | IP制限超過 |
| 503 | AUTH_RATE_LIMIT_UNAVAILABLE | Rate Limiting基盤の通信障害 |
| 503 | AUTH_REFRESH_TOKEN_UNAVAILABLE | Family失効時のRedis通信障害 |
| 500 | AUTH_REFRESH_TOKEN_OPERATION_FAILED | Family失効時の内部障害 |
| 500 | AUTH_LOGOUT_OPERATION_FAILED | LogoutService固有の予期しない障害 |
| 500 | COMMON_INTERNAL_SERVER_ERROR | 共通処理の予期しない内部障害 |

Cookie欠落、不正形式、重複、未発行、期限切れおよび失効済みは
通常のLogout成功として扱い、Refresh Token不正を理由とする
401は返さない。

エラー時には削除用Refresh Cookieを返さない。
Token原文、秘密鍵、内部例外詳細をレスポンスに含めない。

Redis通信障害や応答消失により失効結果が不明となる場合がある。
Backendは自動再試行を行わない。

失効後のCookie生成に失敗した場合でも、
既に失効したFamilyをACTIVEに復元しない。

## 10. Access Tokenの取り扱い

Access TokenはステートレスなJWTである。

Refresh Token Family失効後も既発行Access Tokenは
既存の署名・有効期限・Claim検証および
会員状態確認を満たす間は利用できる。

デフォルトTTLは15分であり、既存の時刻検証ポリシーに従う。

本IssueではAccess Token Blacklist、Redisによる毎回の
JWTセッション確認、全端末失効を追加しない。

FrontendはLogout操作に伴いメモリ上のAccess Tokenを破棄する。

## 11. クラス構成

| クラス | 責務 |
| --- | --- |
| AuthController | Logout APIおよび204応答 |
| LogoutService | Cookie取得、Family失効、削除用Cookie生成 |
| RefreshTokenCookieResolver | Cookieの取得・形式・重複検証 |
| RefreshTokenCookieFactory | 発行用・削除用Cookie生成 |
| RefreshTokenService | 既存Family失効処理および障害分類 |
| RefreshTokenV3Repository | Redis v3およびLua Scriptの実行 |
| PublicApiEndpoints | 公開APIのMethod・Path |
| AuthRateLimitFilter | Logout IP制限 |
| AuthRateLimitProperties | IP専用の制限設定 |
| AuthRateLimitService | Endpoint別制限ポリシー |
| AuthErrorCode | Logout関連エラーコード |

## 12. Frontend連携指針（Backend契約に基づく指針）

既存のFrontend認証機構へ組み込む際の指針とする。

共通Axios ClientのbaseURLが `/api` の場合は
`/auth/logout` を指定する。
`/api/auth/logout` を渡してPrefixを重複させない。

### 12.1 正常なLogout

1. Logout開始状態を設定し、二重操作を防ぐ。
2. 新規Refreshおよび保護APIの自動更新を停止する。
3. 進行中のRefreshの完了を待ち、競合を調整する。
4. 必要に応じてCSRF取得APIを利用する。
5. CSRF CookieとHeaderを送信してLogout APIを実行する。
6. HTTP 204を確認する。
7. メモリ上のAccess Token、会員情報、認証関連状態を破棄する。
8. 認証依存のQueryやCacheを無効化・削除する。
9. ログイン画面へ遷移する。

204にはJSON Bodyが存在しない。
空レスポンスを異常として扱わない。

Refresh TokenはHttpOnly Cookieであるため、
JavaScriptから読み取り・保存・直接削除しない。

### 12.2 エラー時の取り扱い

| 結果 | クライアント側の対応 |
| --- | --- |
| 204 | Logout成功として状態を破棄する |
| 403 | CSRF取得状態を確認し、明示的な再操作を案内する |
| 429 | Retry-Afterを尊重し、連続実行を防ぐ |
| 503 | サービスの一時障害として再操作を案内する |
| 500 | 内部障害として再操作を案内する |
| Timeout / Network Error | 失効結果不明として扱う |

失敗時はサーバー側のログアウト成功を表示しない。

ローカルの認証状態を破棄する場合も、
サーバー側のセッション終了とは区別する。

Logout、Login、Refresh自身は自動Refresh Interceptorの
対象外とし、無限ループや無条件再送を防止する。

### 12.3 タブ間・応答順序の制御

同一Originの複数タブはRefresh Cookieを共有する。

タブ内Single Flightだけでは競合を完全に防げない。
Web LocksやBroadcastChannel等を用いたタブ間調整を
別途設計・検証する。

Logout開始後に完了した古いRefreshのレスポンスから、
メモリ上の認証状態を復元しない。

新規ログインと古いLogoutのCookie削除が競合しないよう、
認証操作の開始・終了順序を管理する。

リクエストのAbortだけではBackend処理の取消しを保証しない。
Cookieの適用を含む応答競合や結果不明時の処理は
実ブラウザー環境で検証する。

## 13. テスト設計

| テストクラス | テスト数 |
| --- | ---: |
| RefreshTokenCookieFactoryTest | 23 |
| RefreshTokenCookieResolverTest | 34 |
| LogoutServiceTest | 20 |
| LogoutControllerTest | 17 |
| LogoutIntegrationTest | 17 |
| AuthRateLimitPropertiesTest | 35 |
| AuthRateLimitServiceTest | 43 |
| AuthRateLimitIntegrationTest | 33 |
| AuthRateLimitRedisFailureIntegrationTest | 1 |
| SecurityConfigTest | 51 |

上記には既存テストおよび本Issueで追加・拡張したテストを含む。

主な検証項目:

- Cookie発行時と削除時の共通属性
- Cookieの欠落・空文字列・不正形式・重複
- 未発行Token、期限切れToken、失効済みFamily
- ACTIVE TokenおよびUSED TokenによるFamily失効
- 別Familyの独立性
- 繰り返しLogoutの冪等性
- RefreshとLogoutの並行実行後のFamily失効
- Redis絶対有効期限の維持
- CSRFおよびIP制限
- 既存DBトランザクション内の実行拒否
- Redis通信障害および内部障害
- エラー時のCookie削除抑止
- 既発行Access Tokenの継続利用

TestcontainersのMySQLおよびRedisを利用する。

Rate Limitingの障害テストは実RedisのCLIENT PAUSEおよび
コンテナ停止を利用する。

Family失効処理の障害テストはRepository Spyによる
例外注入を利用する。
Family失効の瞬間に実Redisを物理的に停止する検証とは区別する。

並行実行テストはリクエスト終了後のFamily状態を検証する。
単一実行で両方の処理順序を強制するものではない。

## 14. テスト実行結果

2026-12-15、Commit 4のローカル実行結果:

| 項目 | 結果 |
| --- | ---: |
| Total Tests | 1,849 |
| Executed Tests | 1,848 |
| Passed | 1,848 |
| Failures | 0 |
| Errors | 0 |
| Expected Skips | 1 |
| Unexpected Skips | 0 |
| Executed Pass Rate | 100.00% |
| Test Classes | 107 |
| Auth / Security Tests | 1,746 / 1,746 |
| Auth / Security Classes | 90 |
| LogoutIntegrationTest | 17 / 17 |

Expected Skipは既存の
`AzureTranslationClientIntegrationTest` の実Azure連携テストである。

### JaCoCo

| Metric | Backend全体 | Auth / Security |
| --- | ---: | ---: |
| Instruction | 97.03% | 99.34% |
| Branch | 91.99% | 98.03% |
| Line | 96.93% | 99.09% |
| Complexity | 91.78% | 97.83% |
| Method | 99.25% | 99.69% |
| Class | 100.00% | 100.00% |

Auth / Securityの集計範囲:

- `com.sisa.domain.auth.*`
- `com.sisa.global.security.*`

LogoutService、AuthController、AuthRateLimitService、
AuthRateLimitFilter、RefreshTokenCookieFactoryおよび
RefreshTokenCookieResolverのInstruction・Lineは100%であり、
存在するBranchも100%である。

既存のRefreshTokenServiceには未検証Branchが2箇所残る。
GlobalExceptionHandlerにも既存の未検証箇所が残る。

JaCoCoはJavaコードを対象とし、
Redis Lua ScriptやFrontendのCoverageを直接計測しない。

### 実行方法

```bash
cd backend
./gradlew spotlessCheck
./gradlew test --tests "*LogoutIntegrationTest"
./gradlew test --tests "*AuthRateLimitRedisFailureIntegrationTest"
./gradlew clean build jacocoTestReport
```

JUnit XML: `backend/build/test-results/test/`

JaCoCo HTML:
`backend/build/reports/jacoco/test/html/index.html`

CI結果はPull Requestで別途確認する。

## 15. 制約事項・後続課題

- Access Tokenの即時失効および全端末失効
- Googleアカウント手動連携・外部IdPのログアウト（Googleログインは#100で実装済み）
- FrontendのRefresh・Logout実装と実ブラウザー検証
- 複数タブ・通信障害・応答順序への追加対策
- テナント・店舗および業務リソースの認可
- 本番HTTPS、Origin、Cookie、機密ログ管理
- Redis容量・Eviction・永続化・障害復旧

必要な対策が完了するまでは開発・テスト環境での利用を前提とする。

## 16. 関連資料

- [会員・認証API設計書](api-design.md)
- [Refresh Token更新API設計・実装ガイド](refresh-api.md)
- [Refresh Token v2設計・実装ガイド](refresh-token-rotation.md)
- [JWT認証設計・実装ガイド](jwt-authentication.md)
- [JWT Access Token設計・実装ガイド](jwt-access-token.md)
- [Localログイン設計・実装ガイド](local-login.md)
- [認証関連API Rate Limiting設計・実装ガイド](rate-limiting.md)

<!-- issue92-docs:v1 -->

## Issue #100：Googleログイン後のLogout

既存 `POST /api/auth/logout` はGoogleログインで発行したFamilyにも適用する。同じ会員の異なるLocalセッションは独立する。Google自体からのサインアウトやGoogleアカウント連携解除は行わない。発行済みAccess Tokenの即時失効は行わない。

詳細：[Google認証設計・実装ガイド](google-authentication.md)。

<!-- issue100-docs:v1 -->
