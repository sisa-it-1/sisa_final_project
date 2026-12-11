# 会員・認証API設計書

- プロジェクト: Tsunagu-Work
- 関連Issue: #34、#37、#39、#43、#48
- 関連設計: [会員・認証データベース設計書](database-design.md)
- 関連設計: [会員登録・メール認証連携設計書](signup-flow.md)
- 関連設計: [メールアドレス認証・会員有効化設計書](email-verification-flow.md)
- 対象: CSRFトークン取得、会員登録、認証メール送信、メールアドレス認証および会員有効化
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

認証コード再発行・再送信API、
未認証アカウントの安全な復旧、
ログイン、JWT、Refresh Tokenおよび
Google OAuth2 / OIDCについては後続Issueで実装する。

不正登録対策およびレート制限が完了するまでは、
開発・テスト環境での利用に限定する。

## 2. 共通仕様

| 項目              | 内容                                                      |
| ----------------- | --------------------------------------------------------- |
| 開発環境Base URL  | `http://localhost:28080`（Nginx経由、デフォルト設定）     |
| APIプレフィックス | `/api/auth`                                               |
| リクエスト        | JSON（POST）                                              |
| 正常レスポンス    | `application/json`                                        |
| エラーレスポンス  | `application/problem+json`（RFC 9457）                    |
| 認証              | 下記2 APIは未認証アクセスを許可                           |
| CSRF              | CookieCsrfTokenRepository、POSTではCookieとトークンを送信 |
| DB                | MySQL / InnoDB、Flyway V1                                 |

## 3. API一覧

| Method | Path                     | 認証 | CSRF検証 | 正常応答    |
| ------ | ------------------------ | ---- | -------- | ----------- |
| GET    | `/api/auth/csrf`         | 不要 | 不要     | 200 OK      |
| POST   | `/api/auth/signup`       | 不要 | 必要     | 201 Created |
| POST   | `/api/auth/verify-email` | 不要 | 必要     | 200 OK      |

その他のAPIは既存のアクセス制御に従う。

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
- 認証状態変更時等のトークン再取得方針はログイン・ログアウトの実装時に定義する。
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

| 値            | 説明                                                                            |
| ------------- | ------------------------------------------------------------------------------- |
| SENT          | SMTPによるメール送信処理が正常に完了した                                        |
| NOT_SENT      | 認証コード発行時のRedis接続障害またはタイムアウトによりメール送信を行っていない |
| NOT_CONFIRMED | メール送信処理の結果を確認できない                                              |

SENTは受信者のメールボックスへの到達を
保証するものではない。

NOT_SENTの場合、Redisに認証情報が存在しないとは限らない。
タイムアウト時にはRedisコマンドが実行済みである可能性がある。

NOT_CONFIRMEDの場合、SMTPサーバーがメールを
受理している可能性があるため、発行済み認証情報は削除しない。

### 5.4 外部システム障害時の応答例

Redis接続障害またはタイムアウトの場合：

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

認証コード入力画面、認証APIとの連携および
認証コード再送信操作については、
後続Issueの実装に合わせて対応する。

## 6. 処理フローとトランザクション

```mermaid
sequenceDiagram
    participant C as Client
    participant S as Spring Security
    participant A as AuthController
    participant B as AuthService
    participant T as SignupTransactionService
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

    else Database registration succeeds
        T->>T: Encode password
        T->>D: Insert users
        T->>D: Insert local_credentials
        T->>D: Commit
        T-->>B: SignupTransactionResult

        B->>V: issueCode(userId)
        V->>R: Save HMAC and TTL

        alt Redis connection failure or timeout
            V-->>B: Exception
            B->>B: NOT_SENT

        else Code issued
            R-->>V: Success
            V-->>B: Verification code

            B->>M: sendVerificationCode(email, code)
            M->>P: SMTP send

            alt Mail delivery failure
                M-->>B: MAIL_SEND_FAILED
                B->>B: NOT_CONFIRMED

            else SMTP send succeeds
                M-->>B: Success
                B->>B: SENT
            end
        end

        B-->>A: SignupResponse
        A-->>C: 201 Created
    end
```

### 6.1 トランザクション境界

SignupTransactionService.signup()の
同一トランザクション内でusersとlocal_credentialsを保存する。

認証情報の保存に失敗した場合は、
会員情報もロールバックする。

AuthService.signup()にはPropagation.NEVERを設定し、
既存のトランザクション内での実行を禁止する。

SignupTransactionService.signup()が正常に返却された後、
RedisおよびSMTPへのアクセスを実行する。

### 6.2 メールアドレスの一意性

メールアドレスの事前存在確認に加え、
MySQLのuk_users_emailによって一意性を保証する。

MySQLの重複キーエラー1062かつ
Hibernateから取得した制約名がuk_users_emailまたは
users.uk_users_emailの場合は、
AUTH_EMAIL_ALREADY_EXISTSに変換する。

それ以外のデータ整合性エラーは元の例外を伝播する。

### 6.3 外部システム障害

RedisConnectionFailureExceptionおよび
QueryTimeoutExceptionはNOT_SENTに変換する。

MAIL_SEND_FAILEDを持つBusinessExceptionは
NOT_CONFIRMEDに変換する。

想定外の例外を一律に正常レスポンスへ変換しない。

MySQLのコミット後に外部システム障害が発生しても、
コミット済みの会員情報はロールバックされない。

詳細については
[会員登録・メール認証連携設計書](signup-flow.md)を参照する。

## 7. エラーレスポンス

| HTTP | code                                | 条件                                                           |
| ---- | ----------------------------------- | -------------------------------------------------------------- |
| 400  | COMMON_VALIDATION_FAILED            | リクエストの入力値が不正                                       |
| 400  | COMMON_MALFORMED_JSON               | JSONの構文等が不正                                             |
| 403  | SECURITY_ACCESS_DENIED              | CSRFトークンがない、または不正                                 |
| 409  | AUTH_EMAIL_ALREADY_EXISTS           | メールアドレスが登録済み、または同時登録による対象一意制約違反 |
| 500  | COMMON_INTERNAL_SERVER_ERROR        | 想定外の内部エラー                                             |
| 400  | AUTH_EMAIL_VERIFICATION_FAILED      | 会員情報、パスワードまたは会員状態が不正                       |
| 400  | AUTH_VERIFICATION_CODE_INVALID      | 認証コード不一致                                               |
| 400  | AUTH_VERIFICATION_CODE_EXPIRED      | 認証コード期限切れまたは未発行                                 |
| 429  | AUTH_VERIFICATION_ATTEMPTS_EXCEEDED | 認証失敗回数の上限到達                                         |
| 503  | AUTH_VERIFICATION_UNAVAILABLE       | Redis接続障害またはタイムアウト                                |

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

| 保存先            | 正常登録時                                      |
| ----------------- | ----------------------------------------------- |
| users             | 1件追加。status=PENDING、email_verified_at=NULL |
| local_credentials | 1件追加。BCryptハッシュを保存                   |
| oauth_accounts    | 追加なし                                        |
| Redis             | auth:email-verification:{userId}を追加          |
| SMTP              | 登録されたメールアドレスへの認証メール送信      |

Redisには認証コードのHMACと認証失敗回数を保存する。

認証情報のTTLは発行時から5分間とする。
認証コードの平文はRedisに保存しない。

既存のV1スキーマを利用し、
新しいFlyway Migrationは追加しない。

## 9. クラス構成

| クラス                              | 役割                                           |
| ----------------------------------- | ---------------------------------------------- |
| AuthController                      | HTTPリクエスト受付、入力値検証、レスポンス返却 |
| AuthService                         | 会員登録およびメールアドレス認証の処理制御     |
| SignupTransactionService            | 会員情報とローカル認証情報のDB保存             |
| SignupTransactionResult             | DB保存処理の内部結果                           |
| SignupRequest                       | 会員登録リクエストDTO                          |
| SignupResponse                      | メール送信状態を含むAPIレスポンスDTO           |
| AuthErrorCode                       | 認証ドメイン固有エラー                         |
| EmailVerificationService            | 認証コードの発行および検証                     |
| VerificationMailService             | 認証メールの構成および送信                     |
| VerificationDeliveryStatus          | 認証メール送信状態の定義                       |
| ValidPassword / PasswordValidator   | パスワード検証                                 |
| CsrfController                      | CSRFトークン取得API                            |
| SecurityConfig                      | アクセス制御およびCSRF対策                     |
| VerifyEmailRequest                  | メール認証リクエストDTO                        |
| VerifyEmailResponse                 | メール認証成功レスポンスDTO                    |
| EmailVerificationTransactionService | メール認証および会員有効化トランザクション     |
| UserRepository                      | 会員取得および悲観的ロック                     |
| User                                | 会員ステータスおよび認証完了日時の管理         |

## 10. テスト仕様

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

## 11. セキュリティおよび後続課題

- メール認証が完了するまで会員をPENDING状態に維持する。
- PENDING会員のログインは後続実装で拒否する。
- 認証コードはSecureRandomによって生成する。
- 認証コードの平文をRedisに保存しない。
- 認証コードの有効期限は5分間とする。
- 認証コードの最大失敗回数は5回とする。
- パスワード、認証コード、秘密鍵をAPIレスポンスに含めない。
- 外部システム障害のログに認証コードや機密情報を出力しない。
- 認証コードの再送信およびAPI単位のレート制限は後続Issueで実装する。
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

メールアドレス認証API、認証コード再送信API、
会員ステータスの変更および不正登録対策については、
後続Issueで実装する。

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

メールアドレス認証APIの実装は完了したが、
認証コード再発行および安全な復旧機能は
後続Issueで実装する。

詳細：

- [メールアドレス認証・会員有効化設計書](email-verification-flow.md)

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
  将来的な再発行機能への案内を行う。
- CSRFエラー時はCSRF Cookieおよびトークンを確認する。
- パスワードや認証コードを永続的に保存しない。
- HTTP 500や通信切断時に無条件で自動再試行しない。

認証コード再発行APIおよびログインAPIは
後続Issueで実装する。

### 14.8 制約事項

Redisの認証コード消費と
MySQLの会員状態変更は独立した処理である。

MySQLがロールバックされた場合でも、
Redisで消費された認証コードは復元されない。

この状態からの安全な復旧処理は
後続Issueで実装する。
