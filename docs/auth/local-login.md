# Localログイン設計・実装ガイド

> Issue #116対応：現在のACCOUNTログイン応答と共通セッション発行順序を記載する。第8章はIssue #62時点の計測記録である。

## 1. 基本情報

| 項目 | 内容 |
| --- | --- |
| プロジェクト | Tsunagu-Work |
| ドメイン | Auth |
| 関連Issue | #62（#54・#56・#60を利用） |
| 実装・ローカル計測日 | 2026-12-13 |
| 計測対象Commit | `a19214f5c4fbc6491ad50ab863376d1100583d23` |

## 2. 目的と実装範囲

メール認証済みのLocal会員に対する認証とTokenの発行・配送を提供する。既存のMySQLスキーマ、CSRF、JWTおよびRedis Token内部基盤を再利用し、Googleログインや保護API認証は対象外とする。

## 3. API仕様

### リクエスト

`POST /api/auth/login`（未認証アクセス可、CSRF検証必須）

```http
Content-Type: application/json
X-XSRF-TOKEN: <GET /api/auth/csrf の JSON token>
Cookie: XSRF-TOKEN=<発行されたCookie値>
```

```json
{
  "email": "user@example.com",
  "password": "<password>"
}
```

メールアドレスは前後空白を除去し小文字化する。必須・メール形式・ASCII・最大254文字を検証する。パスワードは変更せず既存の `ValidPassword` に従う。

### 正常応答（HTTP 200）

```json
{
  "accessToken": "<access-token>",
  "tokenType": "Bearer",
  "expiresIn": 899,
  "user": {
    "userId": 1,
    "email": "user@example.com",
    "displayName": "テストユーザー",
    "status": "ACTIVE"
  },
  "scope": "ACCOUNT",
  "tenantId": null
}
```

Localログインは常にACCOUNTを発行する。`tenantId: null` を省略せず、userの4フィールドは維持する。

`expiresIn` はAccess Tokenの残存秒数（正の値、デフォルト最大900秒）。固定900秒ではない。
`Cache-Control: no-store` を返す。Refresh TokenはJSONに含めず `Set-Cookie` で配送する。

| Cookie属性 | 設定 |
| --- | --- |
| Name | refresh_token |
| HttpOnly | true |
| Secure | デフォルトtrue、ローカルHTTPのみfalse |
| SameSite | Lax |
| Path | /api/auth |
| Domain | 未指定（Host-only） |
| Max-Age | 残存有効期間の秒数（デフォルト最大604800秒） |

### エラー応答

| HTTP | code | 条件 |
| ---: | --- | --- |
| 400 | COMMON_VALIDATION_FAILED / COMMON_MALFORMED_JSON | 入力値・JSON不正 |
| 401 | AUTH_LOGIN_FAILED | 会員不存在、Password不一致、LocalCredentialなし、PENDING/SUSPENDED、メール未認証 |
| 403 | SECURITY_ACCESS_DENIED | CSRF不正・欠落（IP制限を先に評価） |
| 429 | AUTH_RATE_LIMIT_EXCEEDED | IPまたはメール単位の制限超過（Retry-Afterあり） |
| 503 | AUTH_RATE_LIMIT_UNAVAILABLE | Rate Limiting用Redis障害 |
| 503 | AUTH_REFRESH_TOKEN_UNAVAILABLE | Refresh Token管理用Redis障害 |
| 500 | AUTH_LOGIN_OPERATION_FAILED / AUTH_REFRESH_TOKEN_OPERATION_FAILED | ログインまたはToken管理の内部障害 |

通常の認証失敗のdetailは `Invalid email or password.` に統一する。失敗レスポンスはAccess Token・新規Refresh Token Cookieを返さない。既存ブラウザCookieを失敗時に自動削除する仕様ではない。

## 4. 処理フローとトランザクション

```mermaid
flowchart TD
    A["POST /api/auth/login"] --> B["IP Rate Limiting"]
    B --> C["CSRF / Bean Validation"]
    C --> D["Email Rate Limiting"]
    D --> E["LocalAuthenticationService: read-only DB TX"]
    E --> F["DB TX終了"]
    F --> G["Redis v3 ACCOUNT Refresh Family"]
    G --> H["ACCOUNT JWT（sid = Family ID）"]
    H --> I["Refresh Token Cookie"]
    I --> J["200 / no-store"]
    H -. 発行失敗 .-> K["Refresh Token Family失効を試行"]
    I -. 生成失敗 .-> K
```

IP Rate Limiting → CSRF → JSON解析・Bean Validation → Email Rate Limiting → LoginService。

1. `LocalAuthenticationService.authenticate` は読み取り専用DBトランザクションで、JOIN FETCHによりLocalCredentialとUserを取得する。
2. `PasswordEncoder.matches` で照合し、認証情報がない場合はBean初期化時に生成したDummy Hashを照合する。ACTIVEかつメール認証日時ありの場合のみ認証成功とする。
3. DBトランザクション終了後、共通 `LoginSessionIssuer` がv3 ACCOUNT Refresh Family → Family IDをsidとするACCOUNT JWT → Cookie → LoginResponseの順で生成する。`LoginSessionIssuer.issue` は `Propagation.NEVER` により既存トランザクション内の実行を拒否する。
4. Refresh Token発行後にJWT・Cookie・応答生成等が失敗した場合は該当Familyの失効を試みる（Issue #67）。失効自体が失敗してもログイン成功を返さず、残存TokenはTTLで失効する。

Access TokenはDB/Redisに保存しない。Refresh Token原文はRedis/MySQLに保存せず、SHA-256 HashをKeyに用いる。各ログインは独立したToken Familyとjtiを発行する。Family単位の失効は他のFamilyを失効させず、既発行Access Tokenの即時失効も行わない。

IPは30回/1分、正規化メールは5回/5分。成功・失敗を問わず有効な試行を集計し、成功時に初期化しない。IP制限はCSRF・入力検証より先、メール制限は入力検証後。Redis Lua Script、HMAC-SHA256、Fixed Windowを再利用し、Redis障害時はFail Closedとする。永続的アカウントロックではない。

## 5. クラス構成

| クラス | 責務 |
| --- | --- |
| LoginRequest | 入力値検証・メール正規化・toString秘匿 |
| LoginResponse / LoginUserResponse | Access Token・会員情報・scope・tenantIdの応答（userは従来通り） |
| LocalCredentialRepository | メールによるCredential・UserのJOIN FETCH |
| LocalAuthenticationService / LocalAuthenticationResult | パスワード照合・会員状態検証・認証結果 |
| LoginService / LoginResult | Localログインの制御・応答とCookieの分離 |
| LoginSessionIssuer | DBトランザクション外の共通セッション発行・失効補償 |
| LoginCookieProperties / LoginCookieConfig | Cookie設定 |
| RefreshTokenCookieFactory | Cookie属性・残存期間設定 |
| AuthController | メール制限・HTTP応答 |
| AuthRateLimitFilter / AuthRateLimitService | IP・メール単位の試行制限 |
| SecurityConfig | POST /api/auth/loginのみ追加permitAll、CSRF維持 |

## 6. 設定と開発環境での確認

`AUTH_REFRESH_COOKIE_SECURE` は任意（未設定時true）。ローカルHTTPの場合のみ、既存 `.env` またはIntelliJ IDEAの実行構成に以下を追加する。

```dotenv
AUTH_REFRESH_COOKIE_SECURE=false
```

本番ではHTTPSと `true` を必須とする。既存のJWT/HMAC秘密鍵は独立して管理し、`.env`・Password・Token原文をGitやログに公開しない。

1. `docker compose config --quiet` を実行する。
2. `docker compose up -d --build --wait --wait-timeout 180` で起動する。
3. `GET http://localhost:28080/api/health` でHealth Checkを確認する。
4. `GET /api/auth/csrf` のCookieを保持し、JSONのtokenを `X-XSRF-TOKEN` に設定する。Cookie値を直接ヘッダーへ転記しない。
5. メール認証済みのテスト会員で `POST /api/auth/login` を呼び出す。200、no-store、Set-Cookie属性、401・403・429を確認する。

実Tokenは文書やログに記録しない。フロントエンドではAccess Tokenのメモリ保持を推奨し、Refresh TokenはHttpOnly Cookieに委ねる。Issue #85で公開更新APIを実装済み。Frontendの自動更新・タブ間調整は別途Frontend側の実装状況を確認し、Issue #116のscope・tenantId契約との整合性を検証する。

## 7. テスト設計

- 実MySQL・Redis・Spring Security・PasswordEncoder・JWTを接続したLoginIntegrationTest（18件）。
- 正常認証、正規化、Tokenの発行・検証、Cookie属性、Hashベース保存・TTL、同一401、独立セッション・個別失効。
- IP・メール単位の制限、同時8件中5件の成功と3件の429、入力・CSRF不正時のメールカウンター未消費。
- 実CSRF CookieとJSONトークンを使用（MockMvc csrf()との混用を回避）。
- MySQL CHECK制約違反（3819/HY000、chk_users_active_email_verified）を検証。未認証ACTIVEは正常スキーマ上作成不可、サービス側の拒否は単体テストで検証する。
- Propagation.NEVER、Token発行時のDBトランザクション終了、Cookie生成障害時の実Redis補償失効。
- SignupIntegrationTestで実Mailpitによる登録→メール認証→コード再利用拒否→ログインを検証する。
- AuthRateLimitRedisFailureIntegrationTestで実Redis Timeout・接続障害時にログインおよび会員登録を拒否する。
- 例外の機密情報のHTTP応答への非露出を検証。ログ全体の網羅的な検査は行っていない。

## 8. テスト結果・カバレッジ

2026-12-13のローカルGradle XML・JaCoCo XMLの集計結果（CI結果とは区別する）。

### 8.1 バックエンド全体

| 項目 | 結果 |
| --- | ---: |
| Total | 1237 |
| Passed | 1237 |
| Failures | 0 |
| Errors | 0 |
| Skipped | 0 |
| 成功率 | 100.00% |

テストクラス数：70。

| 項目 | カバー済み | 全体 | 未実行 | カバレッジ |
| --- | ---: | ---: | ---: | ---: |
| Instruction Coverage | 5029 | 5154 | 125 | 97.57% |
| Branch Coverage | 466 | 493 | 27 | 94.52% |
| Line Coverage | 1151 | 1183 | 32 | 97.30% |
| Complexity Coverage | 498 | 527 | 29 | 94.50% |
| Method Coverage | 270 | 272 | 2 | 99.26% |
| Class Coverage | 91 | 91 | 0 | 100.00% |

### 8.2 機能別の集計

| 対象 | クラス数 | 成功 / 全体 |
| --- | ---: | ---: |
| Localログイン | 10 | 111 / 111 |
| Rate Limiting | 9 | 229 / 229 |
| JWT Access Token | 7 | 196 / 196 |
| Refresh Token | 14 | 244 / 244 |
| 共通MVC・Security・Signup | 4 | 105 / 105 |

RefreshTokenCookieFactoryTest等は複数のグループに含まれるため合算しない。

### 8.3 Localログイン関連テスト

| テストクラス | 成功 | 全体 |
| --- | ---: | ---: |
| AuthErrorCodeLoginTest | 2 | 2 |
| LocalAuthenticationServiceTest | 10 | 10 |
| LocalCredentialRepositoryTest | 6 | 6 |
| LoginControllerTest | 14 | 14 |
| LoginCookiePropertiesTest | 3 | 3 |
| LoginIntegrationTest | 18 | 18 |
| LoginRequestTest | 21 | 21 |
| LoginResponseTest | 3 | 3 |
| LoginServiceTest | 15 | 15 |
| RefreshTokenCookieFactoryTest | 19 | 19 |

### 8.4 関連クラスのカバレッジ

| クラス | Instruction | Branch | Line |
| --- | ---: | ---: | ---: |
| LoginCookieConfig | 100.00% | N/A | 100.00% |
| LoginCookieProperties | 100.00% | N/A | 100.00% |
| LoginRequest | 100.00% | 100.00% | 100.00% |
| LoginResponse | 100.00% | N/A | 100.00% |
| LoginUserResponse | 100.00% | N/A | 100.00% |
| LocalCredentialRepository | N/A | N/A | N/A |
| LocalAuthenticationResult | 100.00% | N/A | 100.00% |
| LocalAuthenticationService | 100.00% | 100.00% | 100.00% |
| LoginResult | 100.00% | N/A | 100.00% |
| LoginService | 100.00% | 100.00% | 100.00% |
| RefreshTokenCookieFactory | 100.00% | 100.00% | 100.00% |
| AuthRateLimitService | 100.00% | 100.00% | 100.00% |
| AuthRateLimitFilter | 100.00% | 100.00% | 100.00% |
| AuthController | 100.00% | N/A | 100.00% |
| SecurityConfig | 100.00% | N/A | 100.00% |

N/Aは計測対象なし。JaCoCoはJavaバイトコードを対象とし、Redis Lua Scriptは実Redisテストで検証する。カバレッジはセキュリティの完全性を保証しない。

## 9. 制約事項・後続課題

Issue #64でJWT認証Filter・SecurityContextへの登録および `GET /api/auth/me` を実装済み。Issue #67でRefresh Tokenのv2 Family管理・Rotation・Reuse Detection・Family単位の失効を内部実装した。Issue #85で公開更新API、Issue #92でログアウトAPIを実装済み。Issue #100でGoogle ID Tokenによる登録・ログインを実装済み。Googleアカウント手動連携およびテナント・店舗単位の認可は本Issueの対象外。

Dummy Hashと統一401は列挙・時間差への対策の一部であり、完全な防止を保証しない。安全な所有権回復、分散攻撃への対策、メール単位の制限による一時的な利用妨害、本番HTTPS・Cookie・Origin管理、ログの追加検証等は後続課題。開発・テスト環境での利用を前提とする。

## 10. 関連資料

- [会員・認証API設計書](api-design.md)
- [JWT Access Token設計・実装ガイド](jwt-access-token.md)
- [Refresh Token設計・実装ガイド](refresh-token.md)
- [認証関連API Rate Limiting設計・実装ガイド](rate-limiting.md)
- [会員登録・メール認証連携設計書](signup-flow.md)
- [Auth実装](../../backend/src/main/java/com/sisa/domain/auth/)
- [Authテスト](../../backend/src/test/java/com/sisa/domain/auth/)
- [README](../../README.md)

## 11. Issue #64との連携

ログインで発行されたAccess Tokenを `Authorization: Bearer <access-token>` で送信すると保護APIを利用できる。現在の会員情報は `GET /api/auth/me` で取得する。現在のACCOUNT JWTは会社単位の業務APIを利用できない。第8章はIssue #62時点の計測記録として保持する。

- [JWT認証設計・実装ガイド](jwt-authentication.md)

<!-- issue64-docs:v1 -->

## 12. Issue #67との連携

既存ログインのService呼び出し・APIレスポンス・Cookie属性は維持し、Refresh Token保存先をv2 TokenとFamilyへ切り替えた。Cookie生成等の失敗時には該当Familyの失効を試みる。旧v1 Tokenは使用しない。第8章はIssue #62時点の履歴として保持する。

- [Refresh Token v2設計・実装ガイド](refresh-token-rotation.md)

<!-- issue67-docs:v1 -->

現在の公開更新APIの仕様・検証結果は [Refresh Token更新API設計・実装ガイド](refresh-api.md) を参照する。

<!-- issue85-docs:v1 -->

## Issue #92との連携

ログインによって作成された独立したFamilyを、
`POST /api/auth/logout` により失効できる。

LogoutはLocal Credentialや会員情報を変更しない。
発行時と同じCookieのName・Path・Domainを使用して
Max-Age=0の削除用Cookieを返す。

他のログインFamilyおよび既発行Access Tokenを
一括失効するものではない。

詳細：[ログアウトAPI設計・実装ガイド](logout-api.md)。

<!-- issue92-docs:v1 -->

## Issue #100：共通セッション発行

Localログインは従来のメール・パスワード認証を維持する。認証済み会員のAccess Token発行、Refresh Token発行、Cookie生成および失敗時のRefresh Token補償処理を `LoginSessionIssuer` に分離し、Googleログインと共通利用する。DBトランザクション外でセッションを発行する。Issue #100時点ではLocalログインの公開API契約を維持した。Issue #116でscopeとtenantIdを追加した。

詳細：[Google認証設計・実装ガイド](google-authentication.md)。

<!-- issue100-docs:v1 -->
