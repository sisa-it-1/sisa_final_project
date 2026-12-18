# 会員・認証API設計書

- プロジェクト: Tsunagu-Work
- 関連Issue: #34、#37、#39、#43、#48、#52、#54、#56、#60、#62、#64、#67、#85、#92、#100、#116、#134
- 関連設計: [Tenant Context認証基盤・連携ガイド](tenant-context-authentication.md)
- 関連設計: [会社コンテキストAPI設計・Frontend連携ガイド](tenant-context-api.md)
- 関連設計: [ログアウトAPI設計・実装ガイド](logout-api.md)
- 関連設計: [Refresh Token更新API設計・実装ガイド](refresh-api.md)
- 関連設計: [会員・認証データベース設計書](database-design.md)
- 関連設計: [会員登録・メール認証連携設計書](signup-flow.md)
- 関連設計: [メールアドレス認証・会員有効化設計書](email-verification-flow.md)
- 関連設計: [メール認証コード再発行・再送信設計書](email-verification-resend-flow.md)
- 関連設計: [JWT Access Token設計・実装ガイド](jwt-access-token.md)
- 関連設計: [Refresh Token設計・実装ガイド（v1履歴）](refresh-token.md)
- 関連設計: [Refresh Token Rotation設計・実装ガイド（現行v3・v2履歴）](refresh-token-rotation.md)
- 関連設計: [Localログイン設計・実装ガイド](local-login.md)
- 関連設計: [JWT認証設計・実装ガイド](jwt-authentication.md)
- 対象: JWT認証、ログイン会員情報取得、Localログイン、CSRFトークン取得、会員登録、メール認証、会員有効化、認証コード再発行・再送信、Rate Limiting、JWT Access Token内部基盤、Redis Refresh Token内部基盤、Refresh Token更新API、ログアウトAPI、Google認証、Scope認可・Tenant Context認証基盤
- 状態: 実装仕様。実行結果はPRのCIおよびテスト報告を参照すること。

## 1. 目的と対象範囲

会員情報とローカル認証情報を分離し、
メール未認証状態（PENDING）の会員を登録する。

既存の共通例外処理、Spring Security、
Flyway V1およびJPA永続化基盤を利用する。

会員登録時にはMySQLトランザクションの
コミット完了後にRedisによる認証コード発行と
SMTPによる認証メール送信を行う。
Issue #48ではメールアドレス認証APIを実装し、
会員登録時に設定したパスワードおよび
発行済みのメール認証コードを検証する。

認証成功時には会員ステータスを
PENDINGからACTIVEへ変更し、
メール認証完了日時を記録する。

Issue #52では認証コード再発行・再送信APIおよび間隔・回数制限を実装した。
未認証アカウントの安全な所有権回復およびGoogleアカウント手動連携は後続Issueで扱う。Issue #100でGoogle ID Tokenによる登録・ログインを実装した。Issue #85でRefresh Token公開更新API、Issue #92でログアウトAPIを実装した。Issue #62でLocalログインおよびToken配送、Issue #64でJWT認証Filterおよび会員情報取得APIを実装した。
Issue #56ではJWT Access Tokenの内部発行・検証基盤を実装した。公開APIの追加はない。
Issue #60ではv1、Issue #67ではv2 Family管理・Rotation・Reuse Detection・Family単位の失効を実装した。Issue #116で現行のv3へ切り替え、Scope・Tenant Context・認証応答を拡張した。会社選択・切替・解除APIはIssue #134で実装済み。

Issue #54では対象の認証APIにIP・メールアドレス単位のRate Limitingを実装した。
不正登録対策およびその他の必要なセキュリティ対策が完了するまでは、
開発・テスト環境での利用に限定する。

## 2. 共通仕様

| 項目              | 内容                                                      |
| ----------------- | --------------------------------------------------------- |
| 開発環境Base URL  | `http://localhost:28080`（Nginx経由、デフォルト設定）     |
| APIプレフィックス | `/api/auth`                                               |
| リクエスト        | JSON（Refresh・Logout・会社解除DELETEはBody不要）                                              |
| 正常レスポンス    | `application/json`（Logoutは204、Bodyなし）                                        |
| エラーレスポンス  | `application/problem+json`（RFC 9457）                    |
| 認証              | 公開APIは未認証アクセスを許可し、保護APIはBearer認証とScopeに基づく認可が必要                       |
| CSRF              | CookieCsrfTokenRepository、POST/PATCH/DELETE等の非安全MethodではCookieとトークンを送信 |
| DB                | MySQL / InnoDB、Flyway V1                                 |

## 3. API一覧

| Method | Path                                 | 認証 | CSRF検証 | 正常応答    |
| ------ | ------------------------------------ | ---- | -------- | ----------- |
| GET    | `/api/auth/csrf`                     | 不要 | 不要     | 200 OK      |
| POST   | `/api/auth/signup`                   | 不要 | 必要     | 201 Created |
| POST   | `/api/auth/verify-email`             | 不要 | 必要     | 200 OK      |
| POST   | `/api/auth/resend-verification-code` | 不要 | 必要     | 200 OK      |
| POST   | `/api/auth/login` | 不要 | 必要 | 200 OK |
| POST | `/api/auth/refresh` | Access Token不要（Refresh Cookie必須） | 必要 | 200 OK |
| POST | `/api/auth/google/challenge` | 不要 | 必要 | 200 OK |
| POST | `/api/auth/google/login` | 不要（Challenge Cookie必須） | 必要 | 200 OK |
| POST | `/api/auth/logout` | Access Token不要（Refresh Cookie任意） | 必要 | 204 No Content |
| GET | `/api/auth/me` | 必要 | 不要 | 200 OK |
| POST | `/api/auth/tenant-context` | Bearer + Refresh Cookie必須 | 必要 | 200 OK |
| DELETE | `/api/auth/tenant-context` | Bearer + Refresh Cookie必須 | 必要 | 200 OK |

保護対象APIは第24章のScope別アクセス制御に従う。会社選択・切替・解除APIは第25章と詳細設計書を参照する。

GET `/actuator/health`
（Nginx経由では `/api/health`）は
既存の公開APIである。

## 4. CSRFトークン取得API

### 4.1 リクエスト

`GET /api/auth/csrf`

リクエストボディなし。既存のCSRF Cookieがある場合は同一オリジンで送信する。

### 4.2 正常応答

HTTP 200 OK

```json
{
    "headerName": "X-XSRF-TOKEN",
    "parameterName": "_csrf",
    "token": "example-csrf-token"
}
```

| フィールド    | 型     | 説明                             |
| ------------- | ------ | -------------------------------- |
| headerName    | String | POST時に使用するヘッダー名       |
| parameterName | String | CSRFパラメーター名               |
| token         | String | リクエストに使用するCSRFトークン |

必要に応じて `Set-Cookie: XSRF-TOKEN=...; Path=/; HttpOnly` が返される。`Cache-Control: no-store` によりキャッシュを禁止する。トークン文字列は例示である。

### 4.3 クライアント側の取り扱い

- Cookieはブラウザー等のクライアントで保持する。JavaScriptからCookieを読み取る必要はない。
- JSONの `token` を `headerName` で指定されたヘッダーに設定する。
- Spring SecurityのXOR処理により、Cookie値とJSONトークン値は異なる場合がある。Cookieの値をそのままヘッダーへ転記しない。
- ログイン前にCSRF取得APIを利用する。Refresh・Logout時も有効なCSRF CookieとHeaderを送信する。LogoutではCSRF Cookieを削除・Rotationしない。必要に応じてCSRF取得APIを利用する。
- トークンをログや永続ストレージに記録しない。本番環境ではHTTPS、Cookie属性、オリジン制御等を別途確認する。

## 5. 会員登録API

### 5.1 リクエスト

`POST /api/auth/signup`

ヘッダー: `Content-Type: application/json`、`X-XSRF-TOKEN: <取得したトークン>`。取得時のCSRF Cookieを送信する。

```json
{
    "email": "user@example.com",
    "password": "TestPassword123!",
    "displayName": "テストユーザー"
}
```

| フィールド  | 型     | 必須 | 検証・正規化                                                                                           |
| ----------- | ------ | ---- | ------------------------------------------------------------------------------------------------------ |
| email       | String | 必須 | strip()、Locale.ROOTによる小文字化。メール形式、最大254文字、ASCIIの非空白印字可能文字                 |
| password    | String | 必須 | 空白のみ不可、最小8 Unicodeコードポイント、UTF-8最大72バイト、NULおよび不正なUnicode不可。正規化しない |
| displayName | String | 必須 | strip()後に空白のみ不可、最大100 Java文字列長（UTF-16コード単位）                                      |

メールアドレスの検証はBean Validationによる形式検証であり、実在性や所有権を保証しない。パスワードはBCryptの入力上限を考慮する。最低8文字は開発段階のMVP方針であり、公開前に強化を検討する。

### 5.2 正常応答

HTTP 201 Created

```json
{
    "userId": 1,
    "email": "user@example.com",
    "displayName": "テストユーザー",
    "status": "PENDING",
    "verificationDeliveryStatus": "SENT"
}
```

| フィールド                 | 型     | 説明                                |
| -------------------------- | ------ | ----------------------------------- |
| userId                     | Long   | 自動生成された会員ID                |
| email                      | String | 正規化済みメールアドレス            |
| displayName                | String | 正規化済み表示名                    |
| status                     | String | 会員ステータス。会員登録時はPENDING |
| verificationDeliveryStatus | String | 認証メール送信状態                  |

パスワード、パスワードハッシュ、認証コード、
認証コードのHMACおよびトークンは返却しない。

### 5.3 メール送信状態

| 値            | 説明                                                            |
| ------------- | --------------------------------------------------------------- |
| SENT          | SMTPによるメール送信処理が正常に完了した                        |
| NOT_SENT      | 初回発行拒否、Redis接続障害またはタイムアウトによりメール未送信 |
| NOT_CONFIRMED | メール送信処理の結果を確認できない                              |

SENTは受信者のメールボックスへの到達を
保証するものではない。

NOT_SENTの場合、Redisに認証情報が存在しないとは限らない。
タイムアウト時にはRedisコマンドが実行済みである可能性がある。

NOT_CONFIRMEDの場合、SMTPサーバーがメールを
受理している可能性があるため、発行済み認証情報は削除しない。

### 5.4 外部システム障害時の応答例

初回発行拒否、Redis接続障害またはタイムアウトの場合：

HTTP 201 Created

```json
{
    "userId": 1,
    "email": "user@example.com",
    "displayName": "テストユーザー",
    "status": "PENDING",
    "verificationDeliveryStatus": "NOT_SENT"
}
```

SMTP送信障害の場合：

HTTP 201 Created

```json
{
    "userId": 1,
    "email": "user@example.com",
    "displayName": "テストユーザー",
    "status": "PENDING",
    "verificationDeliveryStatus": "NOT_CONFIRMED"
}
```

### 5.5 フロントエンド側の処理方針

HTTP 201は会員情報の作成が完了したことを示す。

認証メール送信の成否は、
verificationDeliveryStatusを基準に判定する。

| 状態          | 推奨する画面処理                             |
| ------------- | -------------------------------------------- |
| SENT          | メール送信完了を案内する                     |
| NOT_SENT      | 会員登録完了とメール未送信を案内する         |
| NOT_CONFIRMED | 会員登録完了とメール送信結果未確認を案内する |

メール送信障害を理由として、
会員登録APIを自動的に再実行しない。

登録済みメールアドレスで再登録を行うと、
409 Conflictが返却される。

認証コード再発行操作はIssue #52のAPIを利用する。画面実装は後続課題とする。

## 6. 処理フローとトランザクション

```mermaid
sequenceDiagram
    participant C as Client
    participant S as Spring Security
    participant A as AuthController
    participant B as AuthService
    participant T as SignupTransactionService
    participant I as InitialEmailVerificationTransactionService
    participant D as MySQL
    participant V as EmailVerificationService
    participant R as Redis
    participant M as VerificationMailService
    participant P as SMTP

    C->>S: GET /api/auth/csrf
    S-->>C: Cookie and JSON token
    C->>S: POST /api/auth/signup
    S->>A: CSRF verification OK
    A->>A: Bean Validation
    A->>B: signup(request)
    B->>T: signup(request)
    T->>D: Begin transaction
    T->>D: Check duplicate email
    alt Duplicate or database failure
        T->>D: Rollback
        T-->>B: Exception
        B-->>A: Exception
        A-->>C: 409 or 500
    else Registration succeeds
        T->>T: Encode password
        T->>D: Insert users and local_credentials
        T->>D: Commit
        T-->>B: SignupTransactionResult
        B->>I: issueCode(userId, email)
        I->>D: Begin new transaction / SELECT FOR UPDATE
        I->>I: Check user ID and PENDING status
        alt Invalid user state
            I->>D: Rollback
            I-->>B: InitialVerificationCodeUnavailableException
            B->>B: NOT_SENT
        else Valid PENDING user
            I->>V: issueCode(userId)
            V->>V: Generate code and calculate HMAC
            V->>R: Execute initial issue Lua Script
            alt Existing verification or restriction data
                R-->>V: Initial issue rejected
                V-->>I: InitialVerificationCodeUnavailableException
                I->>D: Rollback
                I-->>B: InitialVerificationCodeUnavailableException
                B->>B: NOT_SENT
            else Redis connection failure or timeout
                R-->>V: Infrastructure exception
                V-->>I: Exception
                I->>D: Rollback
                I-->>B: Exception
                B->>B: NOT_SENT
            else Code issued
                R-->>V: HMAC, attempts, TTL and cooldown saved
                V-->>I: Verification code
                I->>D: Commit
                alt Transaction failure
                    I-->>B: Exception
                    Note over B,R: Redis updates are not automatically rolled back
                    B-->>A: Exception
                    A-->>C: 500
                else Transaction completes
                    I-->>B: Verification code
                    Note over B,P: SMTP outside MySQL transaction
                    B->>M: sendVerificationCode(email, code)
                    M->>P: SMTP send
                    alt MAIL_SEND_FAILED
                        M-->>B: BusinessException
                        B->>B: NOT_CONFIRMED
                    else SMTP succeeds
                        M-->>B: Success
                        B->>B: SENT
                    end
                end
            end
        end
        opt No unhandled exception
            B-->>A: SignupResponse
            A-->>C: 201 Created
        end
    end
```

### 6.1 トランザクション境界

SignupTransactionServiceでusersとlocal_credentialsを同一トランザクションに保存する。
会員登録のコミット完了後、InitialEmailVerificationTransactionServiceで独立した
トランザクションを開始し、対象会員の悲観的ロックを取得する。
会員IDおよびPENDING状態を確認し、ロック保持中にRedisへ初回認証情報を保存する。
関連Redis Keyが存在する場合は初回発行を拒否し、既存情報を上書きしない。
初回発行トランザクションが正常に終了した後にSMTP送信を行う。
AuthServiceにはPropagation.NEVERを設定し、既存トランザクション内からの呼び出しを禁止する。
MySQLのロールバックによってRedis更新を自動的に取り消すことはできない。

### 6.2 メールアドレスの一意性

メールアドレスの事前存在確認に加え、
MySQLのuk_users_emailによって一意性を保証する。

MySQLの重複キーエラー1062かつ
Hibernateから取得した制約名がuk_users_emailまたは
users.uk_users_emailの場合は、
AUTH_EMAIL_ALREADY_EXISTSに変換する。

それ以外のデータ整合性エラーは元の例外を伝播する。

### 6.3 外部システム障害

会員登録時の初回発行拒否、RedisConnectionFailureExceptionおよびQueryTimeoutExceptionはNOT_SENTに変換する。
再発行時のRedis接続障害およびタイムアウトはHTTP 503に変換する。

MAIL_SEND_FAILEDを持つBusinessExceptionは
NOT_CONFIRMEDに変換する。

想定外の例外を一律に正常レスポンスへ変換しない。

MySQLのコミット後に外部システム障害が発生しても、
コミット済みの会員情報はロールバックされない。

詳細については
[会員登録・メール認証連携設計書](signup-flow.md)を参照する。

Issue #54では業務処理前にRate Limitingを確認する。
通信障害時は503 / AUTH_RATE_LIMIT_UNAVAILABLEを返し、AuthServiceを実行しない。
これは会員登録コミット後のメール認証コード発行障害とは異なる。

## 7. エラーレスポンス

| HTTP | code                                    | 条件                                                           |
| ---- | --------------------------------------- | -------------------------------------------------------------- |
| 400  | COMMON_VALIDATION_FAILED                | リクエストの入力値が不正                                       |
| 400  | COMMON_MALFORMED_JSON                   | JSONの構文等が不正                                             |
| 403  | SECURITY_ACCESS_DENIED                  | CSRFトークンがない、または不正                                 |
| 409  | AUTH_EMAIL_ALREADY_EXISTS               | メールアドレスが登録済み、または同時登録による対象一意制約違反 |
| 500  | COMMON_INTERNAL_SERVER_ERROR            | 想定外の内部エラー                                             |
| 400  | AUTH_EMAIL_VERIFICATION_FAILED          | 会員情報、パスワードまたは会員状態が不正                       |
| 400  | AUTH_VERIFICATION_CODE_INVALID          | 認証コード不一致                                               |
| 400  | AUTH_VERIFICATION_CODE_EXPIRED          | 認証コード期限切れまたは未発行                                 |
| 429  | AUTH_VERIFICATION_ATTEMPTS_EXCEEDED     | 認証失敗回数の上限到達                                         |
| 503  | AUTH_VERIFICATION_UNAVAILABLE           | Redis接続障害またはタイムアウト                                |
| 400  | AUTH_VERIFICATION_RESEND_FAILED         | 会員情報・状態・認証情報・パスワード不正                       |
| 429  | AUTH_VERIFICATION_RESEND_COOLDOWN       | 再発行間隔制限                                                 |
| 429  | AUTH_VERIFICATION_RESEND_LIMIT_EXCEEDED | 再発行回数制限                                                 |
| 429 | AUTH_RATE_LIMIT_EXCEEDED | IPまたはメールアドレス単位のリクエスト制限超過 |
| 503 | AUTH_RATE_LIMIT_UNAVAILABLE | Rate Limiting基盤の通信障害 |
| 401 | AUTH_LOGIN_FAILED | Local認証失敗 |
| 500 | AUTH_LOGIN_OPERATION_FAILED | ログイン内部障害 |
| 503 | AUTH_REFRESH_TOKEN_UNAVAILABLE | Refresh Token管理基盤の通信障害 |
| 500 | AUTH_REFRESH_TOKEN_OPERATION_FAILED | Refresh Token管理内部障害 |

例: HTTP 409 Conflict

```json
{
    "type": "about:blank",
    "title": "Conflict",
    "status": 409,
    "detail": "The email address is already registered.",
    "instance": "/api/auth/signup",
    "code": "AUTH_EMAIL_ALREADY_EXISTS"
}
```

入力値検証エラーの場合は `errors` に `field` と `message` を含む。フィールドの順序と件数は固定しない。フロントエンドは `code` を基準にエラーを判定し、入力値や内部例外の詳細を表示しない。

会員登録時にDBコミット後のRedis接続障害、
RedisタイムアウトまたはMAIL_SEND_FAILEDが発生した場合は、
定義されたメール送信状態とHTTP 201を返却する。

想定外の内部エラーではHTTP 500が返却される場合がある。

HTTP 500や通信切断が発生しても、
会員情報が未登録であるとは限らない。
DBコミット後のエラーでは会員情報が既に登録されている
可能性があるため、会員登録APIの自動再試行は行わない。

## 8. データベースへの反映

| 保存先            | 正常登録時                                                                 |
| ----------------- | -------------------------------------------------------------------------- |
| users             | 1件追加。status=PENDING、email_verified_at=NULL                            |
| local_credentials | 1件追加。BCryptハッシュを保存                                              |
| oauth_accounts    | 追加なし                                                                   |
| Redis             | 認証情報HashおよびCooldown Keyを追加（再発行回数は初回発行では加算しない） |
| SMTP              | 登録されたメールアドレスへの認証メール送信                                 |

Redisには認証コードのHMACと認証失敗回数を保存する。

認証情報のTTLは発行時から5分間とする。
認証コードの平文はRedisに保存しない。

既存のV1スキーマを利用し、
新しいFlyway Migrationは追加しない。

## 9. クラス構成

| クラス                                                 | 役割                                           |
| ------------------------------------------------------ | ---------------------------------------------- |
| AuthController                                         | HTTPリクエスト受付、入力値検証、レスポンス返却 |
| AuthService                                            | 会員登録・メール認証・再発行の処理制御         |
| SignupTransactionService                               | 会員情報とローカル認証情報のDB保存             |
| SignupTransactionResult                                | DB保存処理の内部結果                           |
| SignupRequest                                          | 会員登録リクエストDTO                          |
| SignupResponse                                         | メール送信状態を含むAPIレスポンスDTO           |
| AuthErrorCode                                          | 認証ドメイン固有エラー                         |
| EmailVerificationService                               | 認証コードの初回発行、再発行および検証         |
| VerificationMailService                                | 認証メールの構成および送信                     |
| VerificationDeliveryStatus                             | 認証メール送信状態の定義                       |
| ValidPassword / PasswordValidator                      | パスワード検証                                 |
| CsrfController                                         | CSRFトークン取得API                            |
| SecurityConfig                                         | アクセス制御およびCSRF対策                     |
| VerifyEmailRequest                                     | メール認証リクエストDTO                        |
| VerifyEmailResponse                                    | メール認証成功レスポンスDTO                    |
| EmailVerificationTransactionService                    | メール認証および会員有効化トランザクション     |
| UserRepository                                         | 会員取得および悲観的ロック                     |
| User                                                   | 会員ステータスおよび認証完了日時の管理         |
| ResendVerificationRequest / ResendVerificationResponse | 再発行API DTO                                  |
| InitialEmailVerificationTransactionService             | 初回発行トランザクション                       |
| EmailVerificationResendTransactionService              | 再発行トランザクション                         |
| ResendVerificationTransactionResult                    | 再発行内部結果                                 |
| VerificationResendResult                               | Redis再発行結果                                |

## 10. テスト仕様

Issue #43実装時点のテストケース数：

| テストクラス                 | 件数 | 主な検証対象                                    |
| ---------------------------- | ---: | ----------------------------------------------- |
| SignupTransactionServiceTest |    8 | DB保存処理、重複制約、例外変換                  |
| AuthServiceTest              |    9 | 処理順序、Redis・SMTP障害、例外伝播             |
| AuthControllerTest           |   18 | HTTP応答、入力値検証、メール送信状態            |
| AuthServiceIntegrationTest   |   11 | MySQL保存、ロールバック、コミット時点、並行登録 |
| SignupIntegrationTest        |    4 | MySQL・Redis・Mailpitの全体連携                 |
| 合計                         |   50 | 会員登録処理に直接関連するテスト                |

既存のパスワード検証、CSRF、Security、
メール送信および認証コード管理のテストも維持する。

最終的なテスト件数および実行結果は、
Gradleのテストレポートを参照する。

統合テストにはDockerが必要である。

```bash
cd backend
./gradlew spotlessCheck
./gradlew clean build
```

### Issue #48の追加テスト

- VerifyEmailRequestTest
- EmailVerificationTransactionServiceTest
- AuthServiceTestのメール認証テスト
- AuthControllerTestのメール認証APIテスト
- SecurityConfigTestのアクセス制御テスト
- EmailVerificationIntegrationTest
- SignupIntegrationTestの会員有効化テスト

2026-12-11のローカル全テスト実行結果：

| 項目     | 件数 |
| -------- | ---: |
| Total    |  250 |
| Passed   |  250 |
| Failures |    0 |
| Errors   |    0 |
| Skipped  |    0 |

### Issue #52の追加・更新テスト

ResendVerificationRequestTest、EmailVerificationRepositoryTest、EmailVerificationServiceTest、
InitialEmailVerificationTransactionServiceTest、EmailVerificationResendTransactionServiceTest、
AuthServiceTest、AuthControllerTest、SecurityConfigTest、EmailVerificationServiceIntegrationTest、
AuthServiceIntegrationTest、EmailVerificationResendIntegrationTest、SignupIntegrationTest等で検証する。
最新の実行結果とJaCoCoはGradleレポートおよびCIを参照する。

## 11. セキュリティおよび後続課題

- メール認証が完了するまで会員をPENDING状態に維持する。
- PENDING会員のログインはIssue #62で拒否する。
- 認証コードはSecureRandomによって生成する。
- 認証コードの平文をRedisに保存しない。
- 認証コードの有効期限は5分間とする。
- 認証コードの最大失敗回数は5回とする。
- パスワード、認証コード、秘密鍵をAPIレスポンスに含めない。
- 外部システム障害のログに認証コードや機密情報を出力しない。
- 再発行間隔・回数制限はIssue #52で実装済み。
- 認証関連APIのIP単位・メールアドレス単位のRate LimitingはIssue #54で実装済み。
- ログインAPIのIP・メールアドレス単位の試行制限はIssue #62で実装済みである。
- メールアドレスの存在を409で公開する仕様について、公開前にアカウント列挙対策を行う。
- 第三者による先行登録を防止するため、メール所有権確認と安全なパスワード設定を結び付ける。
- 未認証アカウントの再登録・復旧方針を定義する。
- 認証成功時のRedisとMySQL間の整合性管理を設計する。
- HTTPS、Cookie属性およびログの機密情報保護を公開前に確認する。
- Googleアカウントは同一メールアドレスのみで自動統合しない。
- Googleのみで登録した会員にはローカルパスワードを作成しない。

現時点では開発・テスト環境での利用を前提とする。

## 12. 後続Issueによる実装状況

### Issue #37

Spring MailおよびSMTPによる
共通メール送信基盤の実装が完了した。

詳細については以下を参照する。

- [メール送信基盤 設定・利用ガイド](mail-setup.md)

### Issue #39

Redisによるメール認証コード管理基盤の実装が完了した。

以下の機能を内部サービスとして提供する。

- SecureRandomによる認証コード生成
- HMAC-SHA256による認証コードの保護
- Redisによる認証情報管理
- 有効期限および失敗回数管理
- Lua Scriptによる原子的な認証処理
- 認証コードの再発行

詳細については以下を参照する。

- [メール認証コード管理基盤 設計・実装ガイド](email-verification.md)

### Issue #43

会員登録APIとメール認証コード発行・送信処理を連携した。

以下の機能を実装した。

- 会員登録トランザクションの分離
- AuthServiceによる全体処理の管理
- DBコミット完了後の認証コード発行
- SMTPによる認証メール送信
- verificationDeliveryStatusのAPIレスポンスへの追加
- RedisおよびSMTP障害時の処理
- MySQL・Redis・Mailpitによる全体連携統合テスト

詳細については以下を参照する。

- [会員登録・メール認証連携設計書](signup-flow.md)

メールアドレス認証および会員有効化はIssue #48、認証コード再発行はIssue #52で実装済みである。

### Issue #48

メールアドレス認証APIおよび
会員有効化機能を実装した。

- メールアドレス認証リクエストおよびレスポンスDTO
- 会員状態およびパスワードの検証
- Redis認証コード検証との連携
- PENDINGからACTIVEへの状態変更
- email_verified_atの保存
- 悲観的ロックによる同時実行制御
- 認証エラーおよびRedis障害時の処理
- 単体テスト、APIテストおよび統合テスト

認証コード再発行はIssue #52で実装済みである。安全なアカウント所有権回復は後続課題である。

詳細：

- [メールアドレス認証・会員有効化設計書](email-verification-flow.md)

### Issue #52

メール認証コード再発行・再送信API、Fixed Window方式の制限、初回発行・メール認証との競合制御、
RedisおよびSMTP障害処理を実装した。

- [メール認証コード再発行・再送信設計書](email-verification-resend-flow.md)

### Issue #54

IP・メールアドレス単位のRate Limiting、HMAC、Fixed Window、Retry-AfterおよびFail Closedを実装した。

- [認証関連API Rate Limiting設計・実装ガイド](rate-limiting.md)

### Issue #56

JWT Access Tokenの内部発行・検証、設定値の検証、署名およびClaim検証、例外処理、単体・統合テストを実装した。

- [JWT Access Token設計・実装ガイド](jwt-access-token.md)

### Issue #60

RedisによるRefresh Tokenの内部発行・保存・検証・個別失効、TTL管理、Fail Closed、単体・実Redis統合・セキュリティテストを実装した。

- [Refresh Token設計・実装ガイド](refresh-token.md)

### Issue #62

Local認証、試行制限、Access Token・Refresh Token発行、Cookie配送、API・Security統合テストを実装した。

- [Localログイン設計・実装ガイド](local-login.md)

### Issue #64

JWT認証Filter、現在のDB会員状態確認、SecurityContextへの登録および `GET /api/auth/me` を実装した。

- [JWT認証設計・実装ガイド](jwt-authentication.md)

### Issue #67

Refresh Token v2 Family管理・原子的Rotation・Reuse Detection・Family単位の失効を実装し、既存ログインをv2へ切り替えた。公開更新APIは当時未実装（#85で実装済み）。

- [Refresh Token v2設計・実装ガイド](refresh-token-rotation.md)

## 13. 関連ソース

- [Authドメイン](../../backend/src/main/java/com/sisa/domain/auth/)
- [セキュリティ設定](../../backend/src/main/java/com/sisa/global/security/)
- [Authテスト](../../backend/src/test/java/com/sisa/domain/auth/)
- [セキュリティテスト](../../backend/src/test/java/com/sisa/global/security/)
- [README](../../README.md)

## 14. メールアドレス認証API

### 14.1 リクエスト

`POST /api/auth/verify-email`

Content-Type: application/json

ログインは不要とする。

ただし、CSRF Cookieおよび
有効なCSRFトークンが必要となる。

```json
{
    "email": "user@example.com",
    "password": "TestPassword123!",
    "code": "012345"
}
```

### 14.2 入力値検証

| フィールド | 型     | 必須 | 制約                                     |
| ---------- | ------ | ---- | ---------------------------------------- |
| email      | String | Yes  | メール形式、ASCII、最大254文字           |
| password   | String | Yes  | 最小8コードポイント、UTF-8で最大72バイト |
| code       | String | Yes  | ASCII数字6桁                             |

メールアドレスは既存のUser.normalizeEmail()で
正規化する。

パスワードおよび認証コードに対して
空白除去などの値の変更を行わない。

パスワードの詳細な制約は
既存のValidPasswordおよびPasswordValidatorに従う。

### 14.3 正常応答

HTTP 200 OK

```json
{
    "userId": 1,
    "email": "user@example.com",
    "status": "ACTIVE",
    "emailVerifiedAt": "2026-12-11T11:30:00"
}
```

| フィールド      | 型            | 内容                     |
| --------------- | ------------- | ------------------------ |
| userId          | Long          | 会員ID                   |
| email           | String        | 正規化済みメールアドレス |
| status          | UserStatus    | ACTIVE                   |
| emailVerifiedAt | LocalDateTime | メール認証完了日時       |

emailVerifiedAtはLocalDateTimeとして返却する。
レスポンスにはタイムゾーンオフセットを含まない。

JWTおよびRefresh Tokenは返却しない。

### 14.4 エラー応答

HTTP 400 Bad Request

```json
{
    "type": "about:blank",
    "title": "Bad Request",
    "status": 400,
    "detail": "The verification code is invalid.",
    "instance": "/api/auth/verify-email",
    "code": "AUTH_VERIFICATION_CODE_INVALID"
}
```

存在しない会員、PENDING以外の会員、
ローカル認証情報が存在しない会員および
パスワード不一致については、
共通のAUTH_EMAIL_VERIFICATION_FAILEDを返却する。

### 14.5 会員状態

| 会員状態  | 処理                                 |
| --------- | ------------------------------------ |
| PENDING   | パスワードおよび認証コードを検証する |
| ACTIVE    | メール認証を拒否する                 |
| SUSPENDED | メール認証を拒否する                 |

### 14.6 認証コードの検証結果

| VerificationResult   | HTTP | API処理                    |
| -------------------- | ---- | -------------------------- |
| SUCCESS              | 200  | 会員有効化およびDBコミット |
| INVALID_CODE         | 400  | 認証拒否                   |
| EXPIRED_OR_NOT_FOUND | 400  | 認証拒否                   |
| ATTEMPTS_EXCEEDED    | 429  | 認証拒否                   |

SUCCESSの場合でもMySQLトランザクションが
正常にコミットされなければ、
正常応答を返却しない。

### 14.7 クライアント側の処理方針

- 会員登録後に認証コード入力画面へ遷移する。
- メール認証成功時はログイン画面への遷移を想定する。
- 入力エラー時は対象フィールドの修正を案内する。
- 認証コード不一致時は再入力を案内する。
- 認証コード期限切れまたは上限到達時は、
  Issue #52の再発行APIへの案内を行う。
- CSRFエラー時はCSRF Cookieおよびトークンを確認する。
- パスワードや認証コードを永続的に保存しない。
- HTTP 500や通信切断時に無条件で自動再試行しない。

ログインAPIおよびToken発行・配送はIssue #62で実装済みである。

### 14.8 制約事項

Redisの認証コード消費と
MySQLの会員状態変更は独立した処理である。

MySQLがロールバックされた場合でも、
Redisで消費された認証コードは復元されない。

Issue #52で認証コード再発行・再送信APIを実装した。
会員がPENDING状態で、登録時のパスワードおよび再発行制限の条件を満たす場合は、
新しい認証コードを取得できる。消費済みコードの自動復元は行わない。
第三者による先行登録に対する安全な所有権回復は後続課題とする。

## 15. メール認証コード再発行API

### 15.1 リクエスト

POST `/api/auth/resend-verification-code`

```json
{
    "email": "user@example.com",
    "password": "TestPassword123!"
}
```

ログイン不要。CSRF Cookieおよび有効なCSRFトークンが必要である。

### 15.2 入力値検証

| フィールド | 必須 | 制約                                                                                            |
| ---------- | ---- | ----------------------------------------------------------------------------------------------- |
| email      | 必須 | 正規化後のメール形式、ASCII（0x21–0x7E）、最大254文字                                           |
| password   | 必須 | ValidPassword（8コードポイント以上、UTF-8で72バイト以下、空白のみ・NUL・不正なUTF-8表現は不可） |

メールアドレスはUser.normalizeEmail()で正規化する。パスワードは変更しない。

### 15.3 正常応答

HTTP 200 OK

```json
{
    "userId": 1,
    "email": "user@example.com",
    "status": "PENDING",
    "verificationDeliveryStatus": "SENT"
}
```

PENDING会員のみが対象であり、パスワードの照合を行う。再発行によって会員をACTIVEに変更しない。
SMTP送信障害時はHTTP 200 / NOT_CONFIRMEDを返却し、Redis情報を維持する。
SENTはSMTP処理成功を示し、最終配送を保証しない。NOT_SENTは会員登録APIの状態である。
パスワード、認証コード、HMAC、Access TokenおよびRefresh Tokenは返却しない。

### 15.4 再発行制限

| 項目           | 内容                      |
| -------------- | ------------------------- |
| 再発行間隔     | 60秒                      |
| 制限期間       | 最初の再発行成功から1時間 |
| 最大再発行回数 | 3回                       |
| 制限方式       | Fixed Window              |

初回発行は間隔制限のみ設定し、再発行回数には含めない。
再発行成功時には旧コードを無効化し、失敗回数とコードTTLを初期化する。
再発行拒否時は既存情報およびTTLを変更しない。

### 15.5 エラー応答

| HTTP Status | Error Code                              | 条件                                                   |
| ----------: | --------------------------------------- | ------------------------------------------------------ |
|         400 | AUTH_VERIFICATION_RESEND_FAILED         | 会員なし、対象外の状態、認証情報なし、パスワード不一致 |
|         400 | COMMON_VALIDATION_FAILED                | 入力値不正                                             |
|         400 | COMMON_MALFORMED_JSON                   | JSON不正                                               |
|         403 | SECURITY_ACCESS_DENIED                  | CSRF検証失敗                                           |
|         429 | AUTH_VERIFICATION_RESEND_COOLDOWN       | 間隔制限                                               |
|         429 | AUTH_VERIFICATION_RESEND_LIMIT_EXCEEDED | 回数制限                                               |
| 429 | AUTH_RATE_LIMIT_EXCEEDED | IPまたはメール単位の制限超過 |
| 503 | AUTH_RATE_LIMIT_UNAVAILABLE | Rate Limiting基盤の通信障害 |
|         503 | AUTH_VERIFICATION_UNAVAILABLE           | Redis接続障害・タイムアウト                            |
|         500 | COMMON_INTERNAL_SERVER_ERROR            | 想定外の内部エラー                                     |

### 15.6 クライアント側の処理方針

- 期限切れや認証失敗回数上限到達時に再発行を案内する。
- HTTP 429はエラーコードに応じて案内を区別する。
- SMTP送信結果はverificationDeliveryStatusで判定する。
- 通信障害時に無条件で自動再試行しない。
- パスワードと認証コードを永続的に保存しない。
- 既存の再発行間隔・回数制限ではRetry-Afterを提供しない。
- Issue #54のAUTH_RATE_LIMIT_EXCEEDEDではRetry-Afterを提供する。

詳細：[メール認証コード再発行・再送信設計書](email-verification-resend-flow.md)

## 16. 認証関連API Rate Limiting

### 16.1 制限設定

| Endpoint | IP単位 | メールアドレス単位 |
| --- | --- | --- |
| POST /api/auth/signup | 10回 / 1分 | 5回 / 10分 |
| POST /api/auth/verify-email | 30回 / 1分 | 10回 / 10分 |
| POST /api/auth/resend-verification-code | 20回 / 1分 | 5回 / 10分 |
| POST /api/auth/login | 30回 / 1分 | 5回 / 5分 |
| POST /api/auth/refresh | 60回 / 1分 | 対象外 |
| POST /api/auth/google/challenge | 30回 / 1分 | 対象外 |
| POST /api/auth/google/login | 30回 / 1分 | 対象外 |
| POST /api/auth/logout | 60回 / 1分 | 対象外 |
| POST / DELETE /api/auth/tenant-context（共有） | 30回 / 1分 | 対象外 |

### 16.2 処理順序

IP制限 → CSRF → JSON解析・Bean Validation → メール制限 → AuthServiceまたはLoginService。RefreshはIP制限 → CSRF → Cookie検証 → RefreshService（メール制限なし）。

### 16.3 エラーレスポンス

| HTTP | Error Code | 内容 |
| --- | --- | --- |
| 429 | AUTH_RATE_LIMIT_EXCEEDED | IPまたはメール単位の制限超過 |
| 503 | AUTH_RATE_LIMIT_UNAVAILABLE | Rate Limiting基盤の通信障害 |
| 500 | COMMON_INTERNAL_SERVER_ERROR | 不正なRedisデータ・Luaエラー・その他の内部エラー |

```http
HTTP/1.1 429 Too Many Requests
Content-Type: application/problem+json
Retry-After: 45
```

```json
{
  "type": "about:blank",
  "title": "Too Many Requests",
  "status": 429,
  "detail": "Too many requests. Please try again later.",
  "instance": "/api/auth/signup",
  "code": "AUTH_RATE_LIMIT_EXCEEDED"
}
```

Retry-Afterは残りミリ秒を秒単位へ切り上げた値である。
既存の認証コード失敗回数、再発行間隔・回数制限にはRetry-Afterを設定しない。
503および500でも認証処理を許可しない。

詳細：[認証関連API Rate Limiting設計・実装ガイド](rate-limiting.md)

## 17. JWT Access Token内部基盤

### 17.1 実装範囲

Issue #56は内部コンポーネントを実装した。Issue #116でACCOUNT / TENANT Scope・sid・tenant_idおよびAccessTokenContextを追加した。会員登録・メール認証・再発行のレスポンスおよび既存CSRF設定は維持する。

| メソッド | 戻り値 | 内容 |
| --- | --- | --- |
| `issueAccessToken(Long userId, AccessTokenContext context)` | `IssuedAccessToken` | 認証コンテキスト付きHS256 Access Tokenの発行 |
| `verifyAccessToken(String tokenValue)` | `VerifiedAccessToken` | JWT検証および会員ID・JWT ID・発行日時・有効期限・検証済みAccessTokenContextの取得 |

Bearer形式によるHTTP認証と検証後の会員状態確認はIssue #64で実装済み。業務認可は各ドメインの責務である。

### 17.2 エラーコード（内部基盤）

| HTTP Status | Error Code | 条件 |
| ---: | --- | --- |
| 401 | AUTH_ACCESS_TOKEN_INVALID | null・空白・不正形式・署名不一致・期限切れ・Claim検証失敗等 |
| 500 | AUTH_ACCESS_TOKEN_VALIDATION_FAILED | 想定外の内部検証処理エラー |

上記は `BusinessException` に設定されるステータスとコードであり、本IssueではJWT専用HTTPエンドポイントを提供しない。Issue #64でFilterのHTTP応答およびWWW-Authenticateヘッダーを実装した。

詳細：[JWT Access Token設計・実装ガイド](jwt-access-token.md)

## 18. Redis Refresh Token内部基盤

### 18.1 実装範囲

Issue #60のv1、Issue #67のv2を経てIssue #116で現行v3 Family管理に切り替えた。既存CSRF・Rate Limitingを維持し、Login/Refreshの成功レスポンスにscope・tenantIdを追加した。

| メソッド | 戻り値 | 内容 |
| --- | --- | --- |
| `issueRefreshToken(Long userId)` | `IssuedRefreshToken` | 独立したFamilyとTokenを発行する |
| `verifyRefreshToken(String tokenValue)` | `VerifiedRefreshTokenV3` | Token・Familyの状態、現在Hash、絶対期限・Redis TTL・認証コンテキストを検証する |
| `rotateRefreshToken(String tokenValue)` | `RotatedRefreshToken` | Redis Luaで原子的Rotationを実行し、元のFamilyの絶対期限・認証コンテキストを維持する |
| `revokeRefreshToken(String tokenValue)` | `boolean` | 該当FamilyをREVOKEDへ変更。今回失効した場合true |

USED TokenでRotationを要求するとReuse Detectionにより該当Familyを失効する。別Familyには影響しない。既発行Access Tokenの即時失効は行わない。会員の存在・ACTIVE状態・権限の確認は呼び出し側の責務である。RefreshServiceは会員状態とメール認証を再確認し、TENANTではMembershipAccessによる会社所属を再検証する。ACCOUNTは会社所属再検証を行わない。役割・業務権限は各ドメインの責務。

### 18.2 エラーコード（内部基盤）

| HTTP Status | Error Code | 条件 |
| ---: | --- | --- |
| 401 | AUTH_REFRESH_TOKEN_INVALID | 不正形式、未発行、失効、期限切れ、未来の発行日時、Rotation時の再利用検知 |
| 503 | AUTH_REFRESH_TOKEN_UNAVAILABLE | Redis接続障害・タイムアウト等 |
| 500 | AUTH_REFRESH_TOKEN_OPERATION_FAILED | 不正なRedisデータ、内部障害、発行試行上限等 |

不正な会員IDでの内部発行呼び出しはIllegalArgumentExceptionとする。上記HTTP StatusはBusinessExceptionのErrorCode定義であり、専用HTTP APIの実行結果ではない。

詳細：[Refresh Token Rotation設計・実装ガイド（現行v3・v2履歴）](refresh-token-rotation.md) / [v1設計記録](refresh-token.md)

## 19. メールアドレス・パスワードによるログインAPI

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

LocalログインはACCOUNTを発行し、tenantId:nullを省略しない。userの4フィールドは従来通り。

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

IP Rate Limiting → CSRF → JSON解析・Bean Validation → Email Rate Limiting → LoginService。

1. `LocalAuthenticationService.authenticate` は読み取り専用DBトランザクションで、JOIN FETCHによりLocalCredentialとUserを取得する。
2. `PasswordEncoder.matches` で照合し、認証情報がない場合はBean初期化時に生成したDummy Hashを照合する。ACTIVEかつメール認証日時ありの場合のみ認証成功とする。
3. DBトランザクション終了後、共通 `LoginSessionIssuer` がv3 ACCOUNT Refresh Family → ACCOUNT JWT（sid = Family ID）→ Cookie → LoginResponseの順で生成する。`LoginSessionIssuer.issue` は `Propagation.NEVER` により既存トランザクション内の実行を拒否する。
4. Refresh Token発行後にJWT・Cookie・応答生成等が失敗した場合は該当Familyの失効を試みる（Issue #67）。失効自体が失敗してもログイン成功を返さず、残存TokenはTTLで失効する。

Access TokenはDB/Redisに保存しない。Refresh Token原文はRedis/MySQLに保存せず、SHA-256 HashをKeyに用いる。各ログインは独立したToken Familyとjtiを発行する。Family単位の失効は他のFamilyを失効させず、既発行Access Tokenの即時失効も行わない。

IPは30回/1分、正規化メールは5回/5分。成功・失敗を問わず有効な試行を集計し、成功時に初期化しない。IP制限はCSRF・入力検証より先、メール制限は入力検証後。Redis Lua Script、HMAC-SHA256、Fixed Windowを再利用し、Redis障害時はFail Closedとする。永続的アカウントロックではない。

Issue #64でJWT認証Filter・SecurityContextへの登録および `GET /api/auth/me` を実装済み。Issue #67でRefresh Tokenのv2 Family管理・Rotation・Reuse Detection・Family単位の失効を内部実装した。Issue #85で公開更新API、Issue #92でログアウトAPIを実装済み。Issue #100でGoogle ID Tokenによる登録・ログインを実装済み。Issue #116でScope認可を実装した。会社選択・切替・解除APIはIssue #134で実装済み。Googleアカウント手動連携は後続Issue。業務リソースの権限検証は各ドメインの責務。

Dummy Hashと統一401は列挙・時間差への対策の一部であり、完全な防止を保証しない。安全な所有権回復、分散攻撃への対策、メール単位の制限による一時的な利用妨害、本番HTTPS・Cookie・Origin管理、ログの追加検証等は後続課題。開発・テスト環境での利用を前提とする。

詳細：[Localログイン設計・実装ガイド](local-login.md)

## 20. ログイン会員情報取得API

### 20.1 リクエスト

```http
GET /api/auth/me
Authorization: Bearer <access-token>
```

ACCOUNT / TENANTともに認証必須。GETのためCSRF Token不要。Body・Query Parameterは不要。会員IDは認証済みPrincipalから取得する。

### 20.2 正常応答（HTTP 200）

`Content-Type: application/json`、`Cache-Control: no-store`。

```json
{
  "userId": 1,
  "email": "user@example.com",
  "displayName": "テストユーザー",
  "status": "ACTIVE"
}
```

`MeResponse` は上記4フィールドのみを返し、scope・tenantId・sidは追加しない。Password、Hash、Token、内部認証情報、所属・権限情報は含めない。

### 20.3 エラー応答

| HTTP | Error Code | 条件 |
| --- | --- | --- |
| 401 | SECURITY_UNAUTHORIZED | Token未指定 |
| 401 | AUTH_ACCESS_TOKEN_INVALID | 不正・期限切れToken、無効な会員 |
| 500 | AUTH_ACCESS_TOKEN_VALIDATION_FAILED | JWT検証基盤の内部障害 |
| 500 | COMMON_INTERNAL_SERVER_ERROR | 会員取得等の内部障害 |

401では `WWW-Authenticate: Bearer` を返す。共通認可・CSRFエラーは403 `SECURITY_ACCESS_DENIED`。認証成功は業務権限を保証しない。

詳細：[JWT認証設計・実装ガイド](jwt-authentication.md)

<!-- issue64-docs:v1 -->

<!-- issue67-docs:v1 -->

## 21. Refresh Token更新API（Issue #85）

`POST /api/auth/refresh`。Access Tokenによる認証は不要だが、Refresh Token Cookieと有効なCSRF Cookie・Headerが必要。JSON Bodyは不要。Tokenの取得元は `refresh_token` Cookieのみであり、Authorization Header、Body、QueryのTokenは使用しない。同名Cookieが複数存在する場合は拒否する。

```http
POST /api/auth/refresh
Cookie: XSRF-TOKEN=<csrf-cookie>; refresh_token=<opaque-token>
X-XSRF-TOKEN: <GET /api/auth/csrf のJSON token>
```

正常応答（HTTP 200、`Cache-Control: no-store`）：

```json
{
  "accessToken": "<new-access-token>",
  "tokenType": "Bearer",
  "expiresIn": 899,
  "user": {
    "userId": 1,
    "email": "user@example.com",
    "displayName": "テストユーザー",
    "status": "ACTIVE"
  },
  "scope": "TENANT",
  "tenantId": "101"
}
```

上記はTENANT Familyの更新応答例である。ACCOUNT FamilyではscopeはACCOUNT、tenantIdはnull（省略なし）。TENANTのtenantIdは正のLongの正規JSON文字列とし、内部型はLong。更新前のFamily ID（sid）と認証コンテキストを維持し、新しいjtiを発行する。会社選択APIはIssue #134で実装済みであり、この例は現行Refresh契約を示す。

`expiresIn` はAccess Tokenの残存整数秒（デフォルトTTL 900秒）。新しいRefresh TokenはJSONに含めず `Set-Cookie` で返す。CookieはHttpOnly、Secure（デフォルトtrue）、SameSite=Lax、Path=/api/auth、Domain未指定。Max-AgeはFamilyの絶対期限までの残存整数秒。

| HTTP | Error Code | 条件 |
| --- | --- | --- |
| 401 | AUTH_REFRESH_TOKEN_INVALID | Cookie欠落・重複・不正形式・期限切れ・失効・再利用、無効な会員・TENANT会社所属、旧v2 Token |
| 403 | SECURITY_ACCESS_DENIED | CSRF検証失敗（IP制限が先に適用される） |
| 429 | AUTH_RATE_LIMIT_EXCEEDED | IP制限超過。Retry-Afterを返す |
| 503 | AUTH_RATE_LIMIT_UNAVAILABLE | Rate Limiting基盤の通信障害 |
| 503 | AUTH_REFRESH_TOKEN_UNAVAILABLE | Rotation処理のRedis通信障害 |
| 500 | AUTH_REFRESH_TOKEN_OPERATION_FAILED | Refresh内部障害・Rotation成功後のToken生成等の失敗 |

エラー時には新しいAccess TokenやRefresh Token Cookieを返さず、既存Cookieの自動削除も行わない。POSTのみJWT認証対象外で、GET等の他のHTTP Methodは保護対象のままとする。

処理順序：IP制限（60回/1分）→ CSRF → Cookie形式検証 → v3原子的Rotation → MySQLの会員状態再確認 → TENANTの場合MembershipAccess.requireTenant → JWT発行 → Cookie生成 → 応答。TENANTのMEMBERSHIP_REQUIRED / NOT_FOUNDはAUTH_REFRESH_TOKEN_INVALID（401）に変換し、Rotation後の新TokenでFamily失効を試みる。内部障害は区別し、失効補償自体が失敗しても成功応答を返さない。メール単位のRate Limitingは適用しない。

詳細：[Refresh Token更新API設計・実装ガイド](refresh-api.md)。

<!-- issue85-docs:v1 -->

## 22. ログアウトAPI（Issue #92）

`POST /api/auth/logout`。Access TokenおよびBodyは不要。
有効なCSRF Cookie・Headerが必要である。
Refresh TokenはHttpOnly Cookieからのみ取得する。

有効な形式のCookieが存在する場合はv3の対象Familyを失効する。ACCOUNT / TENANTのACTIVE / USED Tokenに対応し、会社所属再検証は要求しない。v2 Tokenはv3に存在しないTokenとして204およびCookie削除を返し、v2 Keyは変更しない。
Cookie欠落・不正・重複時はFamily失効処理を省略する。
未発行・期限切れ・失効済みTokenも正常終了とする。

| 項目 | 正常応答 |
| --- | --- |
| HTTP Status | 204 No Content |
| Cache-Control | no-store |
| Set-Cookie | refresh_token=、Max-Age=0、Path=/api/auth |
| Body | なし |

削除用Cookieは発行時と同じName・Path・Domain・Secure設定を使用する。
HttpOnly、SameSite=Laxを維持し、Domainは指定しない。

| HTTP | Error Code |
| --- | --- |
| 403 | SECURITY_ACCESS_DENIED |
| 429 | AUTH_RATE_LIMIT_EXCEEDED |
| 503 | AUTH_RATE_LIMIT_UNAVAILABLE |
| 503 | AUTH_REFRESH_TOKEN_UNAVAILABLE |
| 500 | AUTH_REFRESH_TOKEN_OPERATION_FAILED |
| 500 | AUTH_LOGOUT_OPERATION_FAILED |
| 500 | COMMON_INTERNAL_SERVER_ERROR |

エラー時には削除用Refresh Cookieを返さない。

処理順序：IP Rate Limiting → CSRF → Cookie取得 →
対象Family失効（必要時）→ 削除用Cookie生成 → 204応答。

IP制限は60回/1分。メール制限は対象外。
POSTのみJWT認証Filterの対象外とする。
既発行Access Tokenの即時失効は行わない。

詳細：[ログアウトAPI設計・実装ガイド](logout-api.md)。

<!-- issue92-docs:v1 -->

## 23. Google認証API（Issue #100）

### 23.1 Challenge発行

`POST /api/auth/google/challenge`。Access Token・JSON Body不要、有効なCSRF CookieとHeaderが必要。

正常応答：200 OK、`Cache-Control: no-store`、`Content-Type: application/json`。

```json
{
  "nonce": "<server-generated-nonce>",
  "expiresIn": 300
}
```

`Set-Cookie: google_auth_challenge=<opaque-value>; Path=/api/auth/google; Max-Age=300; HttpOnly; Secure; SameSite=Lax`（デフォルト設定の例、Expires等は省略）。Challenge IDはJSONで返さない。NonceをGoogle Identity Servicesの認証要求に使用する。

### 23.2 Googleログイン

`POST /api/auth/google/login`。Access Token不要。CSRF Cookie・HeaderおよびChallenge Cookieが必要。Googleから取得したID Tokenを次のJSONで送信する。

```json
{
  "credential": "<Google-ID-Token>"
}
```

Credentialは必須、空白不可、最大8192文字。署名・Claim・Nonce検証後、既存会員認証または新規登録を行う。正常応答はLocalログインと同じ `LoginResponse`（200 OK、no-store）。

```json
{
  "accessToken": "<application-access-token>",
  "tokenType": "Bearer",
  "expiresIn": 900,
  "user": {
    "userId": 1,
    "email": "user@example.com",
    "displayName": "Google User",
    "status": "ACTIVE"
  },
  "scope": "ACCOUNT",
  "tenantId": null
}
```

GoogleログインはLocalと同じv3 ACCOUNT Familyを先に発行し、そのFamily IDをsidとするACCOUNT JWTを発行する。tenantId:nullは省略しない。

`expiresIn` は実際の残存秒数。Refresh TokenはJSONに含めず、`refresh_token` Cookieで配送する（Path=/api/auth、HttpOnly、SameSite=Lax、Secureは既存設定に従う）。Challenge Cookieは成功時に同一属性・Max-Age=0で削除する。

### 23.3 エラー応答

| HTTP | Code | 主な原因 |
| --- | --- | --- |
| 400 | 共通入力検証エラー | 不正JSON・Credential入力 |
| 401 | AUTH_GOOGLE_CHALLENGE_INVALID | Cookie欠落・重複・不正、期限切れ、Nonce不一致、再利用 |
| 401 | AUTH_GOOGLE_ID_TOKEN_INVALID | 署名・Claim・時刻等の不正 |
| 401 | AUTH_GOOGLE_LOGIN_FAILED | 会員がACTIVEでない、メール認証日時なし |
| 403 | SECURITY_ACCESS_DENIED | CSRF不正（IP制限通過後） |
| 409 | AUTH_EMAIL_ALREADY_EXISTS | 新規Subjectのメールアドレスが登録済み |
| 409 | AUTH_GOOGLE_ACCOUNT_CONFLICT | Subjectの一意制約競合 |
| 429 | AUTH_RATE_LIMIT_EXCEEDED | IP制限超過、Retry-Afterあり |
| 503 | AUTH_GOOGLE_AUTH_DISABLED | Google認証が無効 |
| 503 | AUTH_GOOGLE_AUTH_UNAVAILABLE | Google公開鍵取得・Challenge基盤の通信障害 |
| 503 | AUTH_RATE_LIMIT_UNAVAILABLE / AUTH_REFRESH_TOKEN_UNAVAILABLE | 認証関連Redisの通信障害 |
| 500 | AUTH_GOOGLE_AUTH_OPERATION_FAILED / AUTH_REFRESH_TOKEN_OPERATION_FAILED | 内部処理の異常 |

エラー時に認証Tokenを新規配送しない。Challenge消費後のDB競合・セッション発行失敗ではChallengeを復元しない。Google認証無効時でもRate Limit、CSRF、入力検証による拒否が先行し得る。

### 23.4 後続API

Googleログイン後は既存 `/api/auth/me`、`/api/auth/refresh`、`/api/auth/logout` および `/api/auth/tenant-context` を利用する。手動連携APIは未実装。

詳細：[Google認証設計・実装ガイド](google-authentication.md)。

<!-- issue100-docs:v1 -->

## 24. Scope別APIアクセス制御（Issue #116）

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

### 24.1 認証と業務認可

`AuthenticatedUser` のscopeは役割ではない。会社単位のControllerでは `principal.requireTenantId()` で検証済みの現在会社IDを取得し、`principal.userId()` とともにMembershipAccessおよびDomain Serviceに渡す。Request Header、Query、Bodyの会社IDで認証コンテキストを上書きしない。会社所属・店舗所属・役割・操作権限およびリソースの会社IDはDB上の現在状態で検証する。

### 24.2 会社コンテキスト操作（Issue #134）

POST / DELETE `/api/auth/tenant-context` は実装済み。任意の会社IDではなく、有効な所属とセッション整合性を検証してからTENANTを発行する。第25章および [会社コンテキストAPI設計・Frontend連携ガイド](tenant-context-api.md) を参照。

詳細：[Tenant Context認証基盤・連携ガイド](tenant-context-authentication.md)。

<!-- issue116-docs:v1 -->

## 25. 会社選択・切替・解除API（Issue #134）

POST `/api/auth/tenant-context` はJSON Object `{"tenantId":"101"}` のみを受け付け、正のLongの正規文字列を要求する。DELETEはBodyなし。両MethodはACCOUNT / TENANTから利用でき、Bearer JWT・Refresh Cookie・CSRFを要求する。

200はRefreshResponse（accessToken、tokenType、expiresIn、user、scope、tenantId）、Cache-Control: no-store、新Refresh Cookie。TENANTはtenantId文字列、ACCOUNTはnull。失敗時は新Tokenを配送しない。選択先所属なしは403、非ACTIVE会社は404（所属検証が先）、Context不一致は409、Reuseは401、Rate Limitは429、想定外失敗は500、Redis通信障害は503。POSTとDELETEはIP制限30回/1分を共有する。

通常RefreshはContextを維持し、会社変更はContextとRotationを原子的に更新する。sidと絶対TTLを維持し、jtiを更新する。詳細なJSON例・全エラー契約・Frontendの排他制御・組織APIの既知の制約・検証記録は [会社コンテキストAPI設計・Frontend連携ガイド](tenant-context-api.md)。
