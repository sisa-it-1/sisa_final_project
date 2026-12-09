# 会員・認証API設計書

- 関連Issue: #34（メールアドレス・パスワードによる会員登録APIの実装）
- 関連設計: [会員・認証データベース設計書](database-design.md)
- 対象: CSRFトークン取得、メールアドレス・パスワードによる会員登録
- 状態: 実装仕様。実行結果はPRのCIおよびテスト報告を参照すること。

## 1. 目的と対象範囲

会員情報とローカル認証情報を分離し、メール未認証状態（PENDING）の会員を登録する。既存の共通例外処理、Spring Security、Flyway V1、JPA永続化基盤を利用する。

本Issueではメール送信、メール認証コードの発行・再送・検証、ログイン、JWT、Refresh Token、Google OAuth2 / OIDC、フロントエンド画面の実装は行わない。メール認証および不正登録対策が完了するまで開発・テスト環境での利用に限定する。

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

| Method | Path               | 認証 | CSRF検証 | 正常応答    |
| ------ | ------------------ | ---- | -------- | ----------- |
| GET    | `/api/auth/csrf`   | 不要 | 不要     | 200 OK      |
| POST   | `/api/auth/signup` | 不要 | 必要     | 201 Created |

その他のAPIは既存のアクセス制御に従う。`GET /actuator/health`（Nginx経由では `/api/health`）は既存の公開APIである。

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
    "status": "PENDING"
}
```

| フィールド  | 型     | 説明                     |
| ----------- | ------ | ------------------------ |
| userId      | Long   | 自動生成された会員ID     |
| email       | String | 正規化済みメールアドレス |
| displayName | String | 正規化済み表示名         |
| status      | String | PENDING                  |

パスワード、パスワードハッシュ、トークンは返却しない。メール送信の成功を示す項目は含めない。

## 6. 処理フローとトランザクション

```mermaid
sequenceDiagram
    participant C as Client
    participant S as Spring Security
    participant A as AuthController
    participant B as AuthService
    participant D as MySQL
    C->>S: GET /api/auth/csrf
    S-->>C: Cookie and JSON token
    C->>S: POST /api/auth/signup (Cookie + header)
    S->>A: CSRF verification OK
    A->>A: Bean Validation
    A->>B: signup(request)
    B->>D: existsByEmail
    alt Email already exists
        B-->>A: BusinessException
        A-->>C: 409 Conflict
    else Email not found
        B->>B: PasswordEncoder.encode
        B->>D: INSERT users (PENDING)
        B->>D: INSERT local_credentials
        alt Both writes succeed
            B->>D: COMMIT
            B-->>A: SignupResponse
            A-->>C: 201 Created
        else Database error
            B->>D: ROLLBACK
            B-->>A: Exception
            A-->>C: 409 or 500
        end
    end
```

AuthService.signup()の同一トランザクション内でusersとlocal_credentialsを保存する。認証情報の保存が失敗した場合は会員情報もロールバックする。メールの存在確認だけでは並行登録を防止できないため、最終的な一意性は `uk_users_email` が保証する。

MySQLの重複キーエラー1062かつHibernateから取得した制約名が `uk_users_email` または `users.uk_users_email` の場合は、`AUTH_EMAIL_ALREADY_EXISTS` に変換する。それ以外のデータ整合性エラーは元の例外を伝播する。実DBでの例外変換は統合テストで検証する。

## 7. エラーレスポンス

| HTTP | code                         | 条件                                                           |
| ---- | ---------------------------- | -------------------------------------------------------------- |
| 400  | COMMON_VALIDATION_FAILED     | リクエストの入力値が不正                                       |
| 400  | COMMON_MALFORMED_JSON        | JSONの構文等が不正                                             |
| 403  | SECURITY_ACCESS_DENIED       | CSRFトークンがない、または不正                                 |
| 409  | AUTH_EMAIL_ALREADY_EXISTS    | メールアドレスが登録済み、または同時登録による対象一意制約違反 |
| 500  | COMMON_INTERNAL_SERVER_ERROR | 想定外の内部エラー                                             |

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

## 8. データベースへの反映

| テーブル          | 正常登録時                                      |
| ----------------- | ----------------------------------------------- |
| users             | 1件追加。status=PENDING、email_verified_at=NULL |
| local_credentials | 1件追加。user_idを共有し、BCryptハッシュを保存  |
| oauth_accounts    | 追加なし                                        |
| Redis             | 本Issueでは認証コード、トークンを登録しない     |

既存のV1スキーマを利用し、新しいマイグレーションは追加しない。

## 9. クラス構成

| クラス                            | 役割                                          |
| --------------------------------- | --------------------------------------------- |
| AuthController                    | HTTP受付、@Valid、201レスポンス               |
| AuthService                       | 会員登録、重複処理、トランザクション          |
| SignupRequest                     | 入力DTO、正規化、検証、toStringの機密情報保護 |
| SignupResponse                    | 応答DTO                                       |
| AuthErrorCode                     | 認証ドメイン固有エラー                        |
| ValidPassword / PasswordValidator | パスワード検証                                |
| CsrfController                    | CSRFトークン取得API                           |
| SecurityConfig                    | HTTPメソッド単位の公開経路設定、CSRF維持      |

## 10. テスト仕様

| クラス                     | 今回の追加件数 | 主な検証対象                                   |
| -------------------------- | -------------: | ---------------------------------------------- |
| PasswordValidatorTest      |             11 | 文字数、UTF-8バイト境界、空白、Unicode         |
| AuthServiceTest            |              8 | ビジネスロジック、重複制約変換、例外伝播       |
| AuthControllerTest         |             15 | HTTP応答、Bean Validation、正規化              |
| CsrfControllerTest         |              6 | Cookie発行、実トークンによる検証、欠落、不一致 |
| SecurityConfigTest         |              4 | 公開対象外の経路へのアクセス制御（追加分）     |
| AuthServiceIntegrationTest |              7 | 実MySQL保存、BCrypt、ロールバック、並行登録    |
| 合計                       |             51 | 既存テストを除く追加予定件数                   |

テストコードの最終件数および実行結果はPRで確認する。統合テストにはDockerが必要。開発用MySQL・Redisの事前起動は不要。

```bash
cd backend
./gradlew spotlessCheck
./gradlew clean build
```

## 11. セキュリティおよび後続課題

- メール認証が完了するまでPENDINGのままとする。PENDING会員のログインは後続実装で拒否する。
- メール送信、Redis認証コード（6桁・5分・誤入力上限5回）、再発行、失効、試行回数制限は後続Issueで設計・実装する。
- メールアドレスの存在を409で公開する仕様は開発段階の方針であり、公開前にアカウント列挙対策を検討する。
- 第三者による先行登録を防ぐため、メール所有権の確認と本人によるパスワード設定を安全に結び付ける。未認証アカウントの再登録・回復方針を定義する。
- リクエスト数制限、未認証アカウントの有効期限、HTTPS、Cookie属性、機密情報のログ抑制等を公開前に検証する。
- Googleアカウントは同一メールのみで自動統合しない。Googleのみで登録した会員にはローカルパスワードがない。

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

現時点では既存の会員登録APIの仕様に変更はない。

会員登録APIとの連携、メール認証API、
認証コード再送信APIおよび会員ステータスの変更は、
後続Issueで実装する。

## 13. 関連ソース

- [Authドメイン](../../backend/src/main/java/com/sisa/domain/auth/)
- [セキュリティ設定](../../backend/src/main/java/com/sisa/global/security/)
- [Authテスト](../../backend/src/test/java/com/sisa/domain/auth/)
- [セキュリティテスト](../../backend/src/test/java/com/sisa/global/security/)
- [README](../../README.md)
