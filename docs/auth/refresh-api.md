# Refresh Token更新API設計・実装ガイド

> Issue #116対応：現行のv3 RefreshとTENANT所属再検証を記載する。第8章はIssue #85時点の計測結果であり、v3の計測結果ではない。

- プロジェクト: Tsunagu-Work
- 関連Issue: [#85](https://github.com/sisa-it-1/sisa_final_project/issues/85)
- 前提: #56、#60、#62、#64、#67
- 計測日: 2026-12-14（ローカルGradle XML / JaCoCo XML）
- 計測対象Commit: `a83e5b4cfae16cde65508291adf5b453d27107ce`
- 状態: Backend実装・ローカル検証済み。PR CI・本番環境・Frontend実装とは区別する。

## 1. 目的・対象範囲

Local・Googleログインで発行されたOpaque Refresh Tokenを使用し、新しいJWT Access TokenとRefresh Cookieを発行する。Issue #116のv3 Family管理・Strict Rotation・Reuse Detectionを利用し、Scopeと会社コンテキストを維持する。新しいMySQLテーブル、Flyway Migration、ライブラリ、必須環境変数は追加しない。

対象外: Logout API（#92で別途実装済み）、Access Token Blacklist、全端末失効、会社選択・切替・解除API（#85の対象外、#134で実装済み）、店舗・業務操作の認可、Frontend実装、Redis Cluster、本番デプロイ。

## 2. API仕様

詳細なHTTPリクエスト・レスポンスは [会員・認証API設計書の第21章](api-design.md#21-refresh-token更新apiissue-85) を参照する。

| 項目 | 仕様 |
| --- | --- |
| Method / Path | POST /api/auth/refresh |
| Access Token | 不要。JWT Filter対象外 |
| CSRF | 必須。XSRF-TOKEN CookieとX-XSRF-TOKEN Header（CSRF取得APIのJSON token） |
| Request Body | 不要 |
| Refresh Token | `refresh_token` Cookieのみ。正規Base64 URL-safe、パディングなし43文字（32 bytes） |
| 正常応答 | 200、accessToken、tokenType=Bearer、expiresIn、user、scope、tenantId |
| Cache-Control | no-store |
| Cookie | 新しいRefresh TokenをSet-Cookieで配送。HttpOnly、Secureデフォルトtrue、SameSite=Lax、Path=/api/auth、Domain未指定 |
| IP制限 | 60回/1分。メール単位制限なし |

`GET /api/auth/csrf` から取得したJSONの `headerName` と `token` を使う。CSRF CookieはHttpOnlyのためJavaScriptで読み取らない。Cookieに含まれる値とJSONのtokenは同一文字列であることを前提にしない。

## 3. 処理フローとトランザクション

```mermaid
sequenceDiagram
    participant C as Client
    participant S as Security Filter Chain
    participant A as AuthController
    participant R as RefreshService
    participant D as Redis
    participant U as AuthenticatedUserService / MySQL
    participant M as MembershipAccess
    participant J as JwtTokenProvider
    C->>S: POST /api/auth/refresh (Cookie + CSRF)
    S->>D: IP Rate Limiting
    S->>S: CSRF検証 (JWT Filter対象外)
    S->>A: 許可されたリクエスト
    A->>A: RefreshTokenCookieResolver
    A->>R: refresh(token)
    R->>D: rotateRefreshToken (Lua)
    D-->>R: RotatedRefreshToken
    R->>U: load(userId)
    U-->>R: ACTIVEかつメール認証済みの会員
    opt TENANT Scope
        R->>M: requireTenant(userId, tenantId)
        M-->>R: 有効な会社所属
    end
    R->>J: issueAccessToken(userId, context)
    R->>R: Cookie生成・残存秒数計算
    R-->>A: RefreshResult
    A-->>C: 200 + JSON + Set-Cookie
```

`RefreshService.refresh` は `Propagation.NEVER` を使用する。既存DBトランザクション内での実行を拒否し、会員情報取得は `AuthenticatedUserService.load` のread-onlyトランザクションで行う。RedisとMySQLを単一の分散トランザクションとはしない。

Rotation成功後に会員が見つからない、ACTIVEでない、メール認証されていない場合は401とし、新Tokenを使ってFamilyの失効を試みる。TENANTでは `MembershipAccess.requireTenant` による所属再検証を行い、MEMBERSHIP_REQUIRED / NOT_FOUNDをAUTH_REFRESH_TOKEN_INVALID（401）に変換して同じ失効補償を試みる。ACCOUNTでは所属再検証を行わない。その他の内部障害は認証情報不正と区別し、Rotation後の内部障害として扱う。JWT・Cookie生成等の内部障害も失効を試み、500とする。失効の試行自体が失敗しても成功応答は返さない。Rotation結果が不明で新Tokenを取得できなかった場合は再試行せず失敗する。通信例外後のRedis状態が必ず未変更であるとは保証しない。

## 4. RedisデータとStrict Rotation

| Key | Value（区切り文字 `\|` の正規Record） |
| --- | --- |
| `auth:refresh-token:v3:{tokenHash}` | familyId / state / issuedAt / expiresAt |
| `auth:refresh-family:v3:{familyId}` | userId / familyId / status / currentTokenHash / createdAt / expiresAt / scope / tenantId |
| `auth:rate-limit:ip:refresh:{identifierHash}` | Fixed Windowのカウンター（HMAC-SHA256識別子） |

Tokenの原文はRedis・MySQLに保存しない。Token KeyはSHA-256 Hashを利用する。初回ログイン時に独立したFamilyを作成し、デフォルト7日の絶対期限を定める。Rotation後も同一Family、絶対期限、scope、tenantIdを維持し、旧TokenはUSED、新TokenはACTIVEとなる。JWTのsidは同一Family ID、jtiは新規発行ごとに異なる。ACCOUNTのRedis tenantIdは `-`、TENANTは正規の正のLong文字列。CookieのMax-Ageも残存期間に基づく。Redisの絶対期限はPEXPIRETIMEで検証する。

USED Tokenで更新するとReuse DetectionによってFamilyをREVOKEDにする。別のFamilyは影響を受けない。確認済みToken衝突だけ最大3回の発行試行の範囲で再試行する。通信タイムアウト・結果不明のRotationを自動再試行しない。Luaによる原子性は分散トランザクションや全障害時のロールバックを意味しない。

同一Tokenによる並行更新では200と401が各1件となり得る。再利用検知後は200で配送された新しいRefresh Tokenも利用できない。Grace Periodは設けない。Family失効は既発行Access Tokenの即時失効ではない。保護APIは現在の会員状態を検証する。

詳細: [Refresh Token Rotation設計・実装ガイド](refresh-token-rotation.md) の現行v3契約。v2 Refresh Tokenによる更新は401となる。

## 5. Rate Limiting・エラー処理

```yaml
app:
  auth:
    rate-limit:
      refresh:
        ip:
          max-requests: 60
          window: 1m
```

IP制限はCSRF検証とCookie検証より先に行う。成功・失敗を問わずIPカウンターを消費する。Refreshにはメール単位の設定・処理を設けない。既存のログイン等のカウンターとは分離する。

| HTTP | Error Code | クライアントの対応 |
| --- | --- | --- |
| 401 | AUTH_REFRESH_TOKEN_INVALID | 認証状態を破棄して再ログインを案内 |
| 403 | SECURITY_ACCESS_DENIED | CSRF・Cookieの設定を確認 |
| 429 | AUTH_RATE_LIMIT_EXCEEDED | Retry-Afterを尊重し連続試行しない |
| 503 | AUTH_RATE_LIMIT_UNAVAILABLE | 基盤障害を表示し無限再試行しない |
| 503 | AUTH_REFRESH_TOKEN_UNAVAILABLE | 更新結果不明の可能性。自動再送しない |
| 500 | AUTH_REFRESH_TOKEN_OPERATION_FAILED | 更新失敗。自動再送しない |

失敗時に新しいAccess Token・Refresh Cookieは返さない。遅延した失敗応答が別の成功応答で設定されたCookieを削除することを避けるため、既存Refresh Cookieを自動削除しない。Token原文を例外・ログ・toString・JSONへ不用意に出力しない。全ログ経路の機密保護を保証するものではない。

## 6. Frontend連携方針（Backend契約に基づく指針）

- scope・tenantIdはRefresh成功レスポンスから取得する。ACCOUNTではtenantIdはnull（省略なし）、TENANTでは正のLongの文字列（例: `"101"`）。Java内部はLong。userとMe APIの4フィールドは維持し、expiresInは実際の残存整数秒とする。古い認証操作の応答で現在の認証状態を上書きしない。Frontendの実装状況とは区別する。

- Access Tokenはメモリで保持する。Refresh TokenはHttpOnly Cookieに委ね、localStorage/sessionStorageやJavaScript変数に保存しない。
- 同一OriginのNginx経由を基本とする。Cookie配送に対応するHTTPクライアント設定を使い、別Origin利用時はCORS・credentials・Cookie属性を個別に検証する。本番はHTTPSとSecureを維持する。
- 初回表示で必要に応じてCSRFを取得してRefreshを1回試行する。保護APIのAccess Token期限切れ等による401では、同一実行環境内で共有Promise等のSingle Flightを使う。後続リクエストは同じ更新結果を待ち、成功時に新Access Tokenで元リクエストを最大1回再送する（再送可能な操作に限定）。Refresh・Login等の認証API自体は自動更新Interceptorの対象にしない。
- 複数タブもCookieを共有するため、タブ内Single Flightだけでは競合を防げない。Web Locks / BroadcastChannel等によるタブ間調整を別途設計・検証する。応答消失や通信タイムアウトでRotation結果が不明な場合は同一Tokenの自動再送を禁止する。
- 401による更新失敗は再ログインへ誘導する。403・429・503・500は原因を区別し、無限ループや即時の自動再試行を行わない。Logout APIはIssue #92で実装済み。Logout自身を自動更新Interceptorの対象外とする。

## 7. クラス構成

| クラス | 責務 |
| --- | --- |
| AuthController | Refresh HTTP入出力・no-store・Cookie配送 |
| RefreshTokenCookieResolver | Cookie取得・重複・正規形式の検証 |
| RefreshService | Rotation、会員状態確認、JWT・Cookie生成、失敗時の失効補償 |
| RotatedRefreshToken | Rotation後の会員ID、新Token、TenantContext |
| RefreshResponse / RefreshResult | JSONレスポンスとCookieの分離 |
| RefreshTokenService / RefreshTokenV3Repository | v3 Token・Family操作、障害分類 |
| MembershipAccess | TENANT Refreshの会社所属再検証 |
| AuthRateLimitProperties / AuthRateLimitService / AuthRateLimitFilter | Refresh専用IP制限 |
| PublicApiEndpoints | POST RefreshのみJWT認証対象外 |

## 8. テスト実行結果

Commit `a83e5b4` のローカル集計。CIおよび実ブラウザ・本番環境での検証結果ではない。

| 項目 | 結果 |
| --- | ---: |
| 全テスト | 1746 |
| 成功 / 実行 | 1745 / 1745 |
| Expected skip | 1（AzureTranslationClientIntegrationTest） |
| Failures / Errors / Unexpected skips | 0 / 0 / 0 |
| Test classes | 98 |
| Auth・Security・共通例外処理 | 1692 / 1692（88クラス） |
| 重点回帰 | 439 / 439 |
| RefreshControllerTest | 21 / 21 |
| RefreshServiceTest | 17 / 17 |
| RefreshTokenCookieResolverTest | 34 / 34 |
| RefreshIntegrationTest | 10 / 10 |
| AuthRateLimitRedisFailureIntegrationTest | 1 / 1 |
| LoginIntegrationTest | 18 / 18 |

新規統合テスト10件: ログインと連続更新・Me、Reuse Detectionと別Family、会員停止、Redis Key期限切れ、同時更新、CSRF失敗時の状態維持、IP制限、Cookie生成失敗時の補償、既存DBトランザクション拒否、Rotation Repositoryへの通信例外注入と再試行禁止。実Redisコンテナの停止・タイムアウトではRate Limiting段階で503になることを既存障害テストで確認した。Rotation Repositoryの例外注入と実コンテナ障害は異なる試験であり、実際の応答消失後の書き込み状態までは保証しない。

| JaCoCo指標 | カバレッジ |
| --- | ---: |
| Instruction | 98.33% |
| Branch | 95.83% |
| Line | 98.12% |
| Complexity | 95.56% |
| Method | 99.46% |
| Class | 100.00% |

Commit 5から全指標を維持。RefreshService、CookieResolver、CookieFactory、AuthRateLimitService、AuthRateLimitFilter、RefreshTokenV2RepositoryはInstruction・Branch・Lineが100%。AuthControllerはInstruction・Lineが100%（Branch対象なし）。RefreshTokenServiceのL87・L168に各1未実行分岐（コンパイラ生成分岐の可能性、未確定）、RefreshTokenHasherのL31・L33にSHA-256未提供時の例外処理が残る。Coverageだけを目的とした実装変更は行わない。JaCoCoはLuaの全分岐やセキュリティの完全性を保証しない。

```bash
cd backend
./gradlew spotlessCheck
./gradlew test --tests '*RefreshControllerTest' --tests '*RefreshIntegrationTest'
./gradlew test --tests '*AuthRateLimitRedisFailureIntegrationTest'
./gradlew clean build jacocoTestReport
```

Dockerを起動してTestcontainersを利用する。JUnit XML: `backend/build/test-results/test/`、JaCoCo XML: `backend/build/reports/jacoco/test/jacocoTestReport.xml`。

## 9. 制約事項・後続課題

Frontendの実装・実ブラウザ検証状況は別途確認し、タブ間競合・通信応答消失・Logout連携およびIssue #116のscope・tenantId契約との整合性を検証する。Scope認可はIssue #116で実装済み。会社選択・切替・解除APIはIssue #134で実装済み。各業務Controllerの所属・役割・操作権限の個別検証、Google手動連携、本番HTTPS・Cookie・Origin・ログ管理、Redis容量・Eviction・永続化・障害復旧は後続課題。Strict Rotationでは正常な競合でもFamilyが失効し得る。

## 10. 関連資料

- [会員・認証API設計書](api-design.md)
- [Refresh Token v2設計・実装ガイド](refresh-token-rotation.md)
- [Rate Limiting](rate-limiting.md)
- [Localログイン](local-login.md)
- [JWT認証](jwt-authentication.md)
- [README](../../README.md)

<!-- issue85-docs:v1 -->

## 11. Issue #92との連携

Logoutは対象Refresh Token FamilyをREVOKEDへ変更する。
旧USED TokenからのLogoutでも同じFamilyの失効が可能である。

RefreshとLogoutが並行した場合、Rotationが先に成功しても、
Logout完了後は新旧Refresh Tokenが利用できない。

ただしHTTP応答の順序およびブラウザーのCookie更新は
BackendのFamily失効だけでは制御できない。

FrontendではLogout開始時に新規Refreshを停止し、
進行中Refreshと他タブの認証操作を調整する。
古いRefresh応答から認証状態を復元しない。

Logout後も既発行Access Tokenは既存の時刻・会員状態検証に従う。

詳細：[ログアウトAPI設計・実装ガイド](logout-api.md)。

<!-- issue92-docs:v1 -->

## Issue #100：Googleログイン後の更新API

Google認証後も `POST /api/auth/refresh` を使用する。既存Refresh Cookieから新しいアプリケーションAccess TokenとRefresh Tokenを取得する。Google ID Tokenの再送は不要。Strict Rotationおよび再利用時のFamily失効を統合テストで検証済み。

詳細：[Google認証設計・実装ガイド](google-authentication.md)。

<!-- issue100-docs:v1 -->

## Issue #134：会社Context変更との連携

通常Refreshは更新済みFamilyのContextを維持する。Context変更とRefreshは同じCookieを消費するためFrontendではLogoutも含め共通排他を行う。結果不明の再試行や汎用401リトライによるContext変更の自動再送は行わない。詳細：[会社コンテキストAPI設計・Frontend連携ガイド](tenant-context-api.md)。
