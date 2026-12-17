# メールアドレス認証・会員有効化設計書

## 1. 基本情報

| 項目         | 内容                           |
| ------------ | ------------------------------ |
| プロジェクト | Tsunagu-Work                   |
| 対象機能     | メールアドレス認証・会員有効化 |
| 関連Issue    | #48、#52                       |
| 作成日       | 2026-12-11                     |
| 開発対象     | Backend                        |
| 実装状態     | 実装済み                       |

## 2. 概要

会員登録時に発行されたメール認証コードを利用し、
メールアドレス認証を完了する機能を提供する。

メールアドレス、パスワードおよび認証コードを検証し、
すべての認証条件を満たした場合に、
会員ステータスをPENDINGからACTIVEへ変更する。

既存のMySQL永続化基盤、
Redis認証コード管理基盤および
Spring Securityを利用する。

## 3. 目的

- メールアドレス所有権の確認
- 会員登録時に設定したパスワードの確認
- 未認証会員の有効化
- メール認証完了日時の記録
- 認証コードの一回限りの使用
- 不正な認証リクエストの拒否
- 同時認証リクエストへの対応
- RedisおよびMySQL障害時の安全な失敗処理

## 4. 実装範囲

### 4.1 対象

- メールアドレス認証API
- リクエストおよびレスポンスDTO
- 入力値検証
- 会員状態検証
- パスワード照合
- Redis認証コード検証
- 会員有効化トランザクション
- 悲観的ロック
- 共通エラー処理
- Spring Securityとの連携
- 単体テストおよび統合テスト

### 4.2 対象外

- 認証コード再発行・再送信API（#48では対象外、#52で実装済み）
- 未認証アカウントの安全な復旧
- API単位のRate Limiting（#54で実装済み）
- ログイン
- JWT Access Token
- Redis Refresh Token
- Google OAuth2 / OIDC
- フロントエンド画面

## 5. システム構成

```mermaid
flowchart TD
    C["Client"] --> N["Nginx"]
    N --> S["Spring Security"]
    S --> A["AuthController"]
    A --> AS["AuthService"]
    AS --> T["EmailVerificationTransactionService"]

    T --> U["UserRepository"]
    T --> LC["LocalCredentialRepository"]
    T --> P["PasswordEncoder"]
    T --> V["EmailVerificationService"]

    U --> M[("MySQL")]
    LC --> M

    V --> H["VerificationCodeHasher"]
    V --> R["EmailVerificationRepository"]
    R --> L["Redis Lua Script"]
    L --> RD[("Redis")]
```

## 6. API仕様

### 6.1 Endpoint

| 項目         | 内容                   |
| ------------ | ---------------------- |
| Method       | POST                   |
| Path         | /api/auth/verify-email |
| Content-Type | application/json       |
| ログイン     | 不要                   |
| CSRF         | 必要                   |
| 正常応答     | 200 OK                 |

### 6.2 Request

```json
{
    "email": "user@example.com",
    "password": "TestPassword123!",
    "code": "012345"
}
```

### 6.3 入力値検証

| 項目     | 制約                                           |
| -------- | ---------------------------------------------- |
| email    | 必須、メール形式、ASCII、最大254文字           |
| password | 必須、最小8コードポイント、UTF-8で最大72バイト |
| code     | 必須、ASCII数字6桁                             |

メールアドレスは正規化する。

パスワードおよび認証コードは
入力された値をそのまま検証する。

認証コードの先頭の0を維持するため、
String型を使用する。

VerifyEmailRequestのtoString()を
オーバーライドし、
機密情報を出力しない。

### 6.4 Response

HTTP 200 OK

```json
{
    "userId": 1,
    "email": "user@example.com",
    "status": "ACTIVE",
    "emailVerifiedAt": "2026-12-11T11:30:00"
}
```

メール認証成功時には
会員ID、メールアドレス、
会員状態および認証完了日時を返却する。

パスワード、認証コード、HMAC値、
Access TokenおよびRefresh Tokenは返却しない。

## 7. クラス構成

| クラス                              | 役割                         |
| ----------------------------------- | ---------------------------- |
| VerifyEmailRequest                  | 入力値検証およびメール正規化 |
| VerifyEmailResponse                 | 認証成功レスポンス           |
| AuthController                      | HTTPリクエスト受付           |
| AuthService                         | メール認証処理の委譲         |
| EmailVerificationTransactionService | 認証処理および会員状態変更   |
| UserRepository                      | 会員取得および行ロック       |
| LocalCredentialRepository           | ローカル認証情報の取得       |
| PasswordEncoder                     | パスワード照合               |
| EmailVerificationService            | 認証コード検証               |
| EmailVerificationRepository         | Redis Lua Script実行         |
| VerificationCodeHasher              | HMAC-SHA256計算              |
| User                                | 会員状態および認証日時の管理 |
| AuthErrorCode                       | 認証関連エラー定義           |
| SecurityConfig                      | APIアクセス制御              |

## 8. 認証処理

### 8.1 処理シーケンス

```mermaid
sequenceDiagram
    participant C as Client
    participant S as Spring Security
    participant A as AuthController
    participant AS as AuthService
    participant T as EmailVerificationTransactionService
    participant D as MySQL
    participant V as EmailVerificationService
    participant R as Redis

    C->>S: POST /api/auth/verify-email
    S->>S: CSRF検証
    S->>A: リクエスト
    A->>A: 入力値検証
    A->>AS: verifyEmail(request)
    AS->>T: verifyEmail(request)
    T->>D: Transaction開始
    T->>D: 会員取得・PESSIMISTIC_WRITE
    D-->>T: User
    T->>T: PENDING状態確認
    T->>D: LocalCredential取得
    T->>T: PasswordEncoder.matches()
    T->>V: verifyCode(userId, code)
    V->>R: Lua Script実行

    alt 認証コードが正しい
        R->>R: 認証情報削除
        R-->>V: SUCCESS
        V-->>T: SUCCESS
        T->>T: User.verifyEmail()
        T->>D: Dirty Checking / UPDATE
        T->>D: Commit
        D-->>T: Commit完了
        T-->>AS: VerifyEmailResponse
        AS-->>A: VerifyEmailResponse
        A-->>C: 200 OK
    else 認証コードが不正
        R-->>V: VerificationResult
        V-->>T: 認証失敗
        T->>D: Rollback
        T-->>AS: BusinessException
        AS-->>A: BusinessException
        A-->>C: ProblemDetail
    end
```

会員状態またはパスワードの検証に失敗した場合は、
Redis認証コード検証を実行しない。

### 8.2 会員状態確認

メールアドレス認証は
PENDING状態の会員のみ実行可能とする。

| 会員状態  | 認証可否 |
| --------- | -------- |
| PENDING   | 可能     |
| ACTIVE    | 不可     |
| SUSPENDED | 不可     |

存在しない会員および認証不可能な会員については、
AUTH_EMAIL_VERIFICATION_FAILEDを返却する。

### 8.3 パスワード検証

ローカル認証情報は
user_idを利用して取得する。

PasswordEncoder.matches()を使用し、
入力されたパスワードと保存済みハッシュを照合する。

不一致の場合は認証処理を中断する。

この場合、Redisの認証コードおよび
認証失敗回数を変更しない。

### 8.4 Redis認証コード検証

既存のEmailVerificationServiceを利用する。

認証コードの仕様：

| 項目         | 内容             |
| ------------ | ---------------- |
| 桁数         | 6桁              |
| 文字種       | ASCII数字        |
| 有効期限     | 発行から5分間    |
| 最大失敗回数 | 5回              |
| 保存方式     | HMAC-SHA256      |
| 検証方式     | Redis Lua Script |
| 認証成功時   | 認証情報削除     |

| VerificationResult   | 処理                 |
| -------------------- | -------------------- |
| SUCCESS              | 会員有効化処理へ進む |
| INVALID_CODE         | 認証拒否             |
| EXPIRED_OR_NOT_FOUND | 認証拒否             |
| ATTEMPTS_EXCEEDED    | 認証拒否             |

5回目の不一致によって上限に達した場合、
その認証コードは使用できなくなる。

上限到達後は正しいコードでも認証を拒否する。

## 9. 会員状態管理

```mermaid
stateDiagram-v2
    [*] --> PENDING: メール会員登録
    PENDING --> ACTIVE: メール認証成功・DB Commit
    PENDING --> PENDING: 認証失敗
    PENDING --> PENDING: Redis障害
    PENDING --> PENDING: DB Rollback
```

認証に成功した場合、
User.verifyEmail()を呼び出す。

以下の値を更新する。

- status = ACTIVE
- email_verified_at = 認証完了日時

既存のJPA Auditingによって
updated_atも管理される。

SUSPENDED会員の停止解除処理は
今回の実装範囲に含まれない。

## 10. データベースへの反映

### 10.1 MySQL

認証前：

| カラム            | 値      |
| ----------------- | ------- |
| status            | PENDING |
| email_verified_at | NULL    |

認証後：

| カラム            | 値           |
| ----------------- | ------------ |
| status            | ACTIVE       |
| email_verified_at | 認証完了日時 |

ユーザー情報の更新には
JPA Dirty Checkingを利用する。

local_credentialsのpassword_hashは変更しない。

oauth_accountsに対する追加・更新も行わない。

既存のDBスキーマおよびFlyway Migrationを維持する。

### 10.2 Redis

Key：

```text
auth:email-verification:{userId}
```

Hash：

| Field    | 内容               |
| -------- | ------------------ |
| codeHash | 認証コードのHMAC値 |
| attempts | 認証失敗回数       |

認証失敗時は既存のLua Scriptによって
失敗回数を更新する。

認証成功時にはキーを削除する。

### 10.3 日時管理

email_verified_atは
既存のLocalDateTime型を利用する。

現在の実装では
LocalDateTime.now()によって取得した日時を設定する。

レスポンスにはタイムゾーンオフセットを含まない。

運用環境のタイムゾーン設定に依存するため、
公開前に既存のUTCベースのJPA Auditing方針との
整合性を確認する。

## 11. トランザクション管理

### 11.1 AuthService

AuthService.verifyEmail()には
Propagation.NEVERを設定する。

既存のトランザクション内からの呼び出しを禁止し、
EmailVerificationTransactionServiceに
認証処理を委譲する。

### 11.2 EmailVerificationTransactionService

@Transactionalによって
MySQLトランザクションを開始する。

以下の処理を同一トランザクション内で実行する。

1. 会員取得およびロック
2. 会員状態確認
3. ローカル認証情報取得
4. パスワード照合
5. Redis認証コード検証
6. 会員状態変更
7. 認証完了日時設定
8. MySQLコミット

RuntimeException発生時には
MySQLトランザクションをロールバックする。

### 11.3 MySQLとRedis間の整合性

Redisの認証コード消費処理は
MySQLトランザクションの管理対象ではない。

```mermaid
flowchart TD
    A["Redis認証成功"] --> B["認証情報削除"]
    B --> C["MySQL会員状態更新"]
    C --> D{"DB Commit"}
    D -->|成功| E["ACTIVE / 認証情報なし"]
    D -->|Rollback確定| F["PENDING / 認証情報なし"]
    F --> G["再発行条件を満たす場合は再発行APIによる復旧"]
```

Redis認証成功後にMySQLがロールバックされた場合、
会員情報はPENDING状態のままとなる。

ただし、消費された認証コードは復元しない。

Issue #52で認証コード再発行・再送信APIを実装した。
会員がPENDING状態で、登録時のパスワードおよび再発行制限の条件を満たす場合は、
新しい認証コードを取得できる。消費済みコードの自動復元は行わない。
第三者による先行登録に対する安全な所有権回復は後続課題とする。

コミット応答の消失など、
コミット結果そのものが不明な場合については、
単純にロールバック済みとは判断しない。

## 12. 同時実行制御

UserRepository.findByEmailForUpdate()に
PESSIMISTIC_WRITEを設定する。

同一会員への認証リクエストを直列化し、
複数リクエストによる会員状態の重複更新を防止する。

```mermaid
sequenceDiagram
    participant A as Request A
    participant B as Request B
    participant M as MySQL
    participant R as Redis

    A->>M: 行ロック取得
    M-->>A: PENDING
    B->>M: 同一会員の行ロック要求
    Note over B,M: ロック待機
    A->>R: 認証コード検証
    R-->>A: SUCCESS
    A->>M: ACTIVE更新・Commit
    M-->>A: Commit完了
    M-->>B: ACTIVE
    B->>B: 認証拒否
    A-->>A: 200 OK
    B-->>B: 400 Bad Request
```

Redis Lua Scriptによる
認証コードの原子的な検証も維持する。

### メール認証と再発行の競合制御

Issue #52では初回発行、メール認証、再発行が同一会員レコードを悲観的ロックする。
認証が先に成功すればACTIVEとして後続再発行を拒否し、再発行が先に成功すれば旧コードを拒否する。
遅延した初回発行は既存情報を上書きしない。

- [メール認証コード再発行・再送信設計書](email-verification-resend-flow.md)

## 13. エラー処理

| HTTP | Error Code                          |
| ---- | ----------------------------------- |
| 400  | AUTH_EMAIL_VERIFICATION_FAILED      |
| 400  | AUTH_VERIFICATION_CODE_INVALID      |
| 400  | AUTH_VERIFICATION_CODE_EXPIRED      |
| 429  | AUTH_VERIFICATION_ATTEMPTS_EXCEEDED |
| 503  | AUTH_VERIFICATION_UNAVAILABLE       |
| 400  | COMMON_VALIDATION_FAILED            |
| 400  | COMMON_MALFORMED_JSON               |
| 403  | SECURITY_ACCESS_DENIED              |
| 500  | COMMON_INTERNAL_SERVER_ERROR        |

エラーレスポンスは
既存のProblemDetail形式を利用する。

存在しない会員、パスワード不一致、
認証不可能な会員状態については、
共通エラーを返却する。

RedisConnectionFailureExceptionおよび
QueryTimeoutExceptionについては、
AUTH_VERIFICATION_UNAVAILABLEへ変換する。

想定外の内部エラーは
既存の共通例外処理に委ねる。

## 14. 障害発生時の処理

| 障害・失敗            | MySQL              | Redis                    |
| --------------------- | ------------------ | ------------------------ |
| パスワード不一致      | PENDING維持        | 変更なし                 |
| コード不一致          | PENDING維持        | 失敗回数増加             |
| コード期限切れ        | PENDING維持        | 認証情報なし             |
| 失敗回数上限到達      | PENDING維持        | 使用制限                 |
| Redis接続障害         | ACTIVEへ変更しない | 実行結果による           |
| Redisタイムアウト     | ACTIVEへ変更しない | 実行結果が不明な場合あり |
| 認証成功・DB Commit   | ACTIVE             | 認証情報削除             |
| 認証成功・DB Rollback | PENDING維持        | 認証情報削除済み         |

Redis障害およびDB障害発生時に、
無条件の自動再試行や認証情報復元を行わない。

## 15. Spring SecurityおよびCSRF

以下のAPIについて、
未認証アクセスを許可する。

- GET /api/auth/csrf
- POST /api/auth/signup
- POST /api/auth/verify-email

HTTP Methodおよびパスを個別に指定する。

/api/auth/\*\*全体を無条件に公開しない。

メール認証APIでは
既存のCSRF検証を維持する。

クライアントはGET /api/auth/csrfを呼び出し、
XSRF-TOKEN Cookieを保持する。

JSONレスポンス内のtokenを
X-XSRF-TOKENヘッダーに設定し、
CookieとともにPOSTリクエストを送信する。

Cookieの値とレスポンスのtokenは
異なる場合がある。

## 16. テスト設計

### 16.1 テストクラス

| クラス                                  | 種別                          |
| --------------------------------------- | ----------------------------- |
| VerifyEmailRequestTest                  | DTO検証                       |
| EmailVerificationTransactionServiceTest | 単体                          |
| AuthServiceTest                         | 単体                          |
| AuthControllerTest                      | API                           |
| SecurityConfigTest                      | Security                      |
| EmailVerificationIntegrationTest        | MySQL・Redis統合              |
| SignupIntegrationTest                   | MySQL・Redis・Mailpit全体連携 |

### 16.2 テスト項目

| 項目                             | 期待結果                       |
| -------------------------------- | ------------------------------ |
| 正常な認証                       | ACTIVEへの状態変更             |
| メール認証日時                   | DB保存                         |
| 不正なパスワード                 | 認証拒否・Redis変更なし        |
| 不正なコード                     | 認証拒否・失敗回数増加         |
| 期限切れ                         | 認証拒否                       |
| 失敗回数上限到達                 | 正しいコードでも認証拒否       |
| ACTIVE会員                       | 重複認証拒否                   |
| SUSPENDED会員                    | 認証拒否                       |
| 存在しない会員                   | 認証拒否                       |
| 認証コード再利用                 | 拒否                           |
| 同時認証                         | 一方のみ成功                   |
| Redis障害                        | PENDING維持                    |
| DB Rollback                      | PENDING維持                    |
| 既存トランザクション内の呼び出し | 拒否                           |
| CSRFトークンなし                 | 403                            |
| 不正な入力値                     | 400                            |
| 不正なJSON                       | 400                            |
| 全体連携                         | 会員登録から会員有効化まで成功 |

### 16.3 テスト環境

- Spring Profile: test
- MySQL: 8.4.11
- Redis: 8.4.9-alpine
- Mailpit: v1.33.1
- Testcontainers
- JUnit
- Mockito
- AssertJ
- MockMvc

開発環境と分離した
テスト用コンテナを利用する。

### 16.4 障害テストの方式

Redis接続障害およびタイムアウトについては、
Mockito Spyを利用した例外注入によって検証する。

DBロールバックテストでは、
実際のRedis認証コード検証を実行し、
EntityManager.flush()によって
MySQLのUPDATEを実行する。

その後、TransactionSynchronizationの
beforeCommitで例外を発生させる。

これによって実際のMySQLロールバックと、
Redis認証情報が復元されないことを確認する。

実際のDBサーバー停止、
Redisサーバー停止および
ネットワーク切断そのものの検証ではない。

### 16.5 テスト実行

```bash
cd backend

./gradlew spotlessCheck

./gradlew clean build
```

### 16.6 テスト実行結果

実行日：2026-12-11

対象：バックエンド全テスト

| 項目     | 結果 |
| -------- | ---: |
| Total    |  250 |
| Passed   |  250 |
| Failures |    0 |
| Errors   |    0 |
| Skipped  |    0 |
| 成功率   | 100% |

テストレポート：

```text
backend/build/reports/tests/test/index.html
```

JaCoCoレポート：

```text
backend/build/reports/jacoco/test/html/index.html
```

上記はローカルでの自動テスト実行結果である。

## 17. 開発環境での動作確認

### 17.1 サービス起動

```bash
docker compose up -d --build --wait --wait-timeout 180

docker compose ps
```

### 17.2 接続先

| サービス     | URL                                          |
| ------------ | -------------------------------------------- |
| Nginx        | http://localhost:28080                       |
| Health Check | http://localhost:28080/api/health            |
| CSRF         | http://localhost:28080/api/auth/csrf         |
| 会員登録     | http://localhost:28080/api/auth/signup       |
| メール認証   | http://localhost:28080/api/auth/verify-email |
| Mailpit      | http://localhost:28025                       |

上記はデフォルト設定の接続先である。

### 17.3 確認手順

1. CSRFトークンを取得する。
2. 新規会員登録を行う。
3. HTTP 201およびSENTを確認する。
4. MySQLでPENDING状態を確認する。
5. Mailpitで認証メールを確認する。
6. Redis認証情報およびTTLを確認する。
7. 不正なパスワードで認証を試行する。
8. Redisの失敗回数が変化しないことを確認する。
9. 不正な認証コードで認証を試行する。
10. Redisの失敗回数増加を確認する。
11. 正しいパスワードおよび認証コードで認証する。
12. HTTP 200およびACTIVEを確認する。
13. MySQLの認証日時保存を確認する。
14. Redis認証情報の削除を確認する。
15. 同じ認証コードで再認証できないことを確認する。

### 17.4 MySQL確認

```sql
SELECT
    id,
    email,
    status,
    email_verified_at
FROM users
WHERE email = 'verification-test48@example.com';
```

### 17.5 Redis確認

実際の会員IDを使用する。

```redis
HGETALL auth:email-verification:1

TTL auth:email-verification:1

EXISTS auth:email-verification:1
```

認証成功後はEXISTSの結果が0となる。

手動確認結果は自動テスト結果とは区別して記録する。

## 18. セキュリティ方針

- 認証コードはSecureRandomによって生成する。
- Redisに平文の認証コードを保存しない。
- パスワードはPasswordEncoderによって照合する。
- 認証成功時に認証コードを消費する。
- 認証コードの有効期限を5分間とする。
- 最大認証失敗回数を5回とする。
- 認証リクエストの機密情報をログに出力しない。
- APIレスポンスに機密情報を含めない。
- CSRF検証を維持する。
- アカウント状態に関するエラーを可能な限り共通化する。
- JWTおよびRefresh Tokenを今回の認証処理では発行しない。

## 19. 制約事項

### 19.1 MySQLとRedis間の整合性

両データストア間の完全な原子性は保証しない。

Redis認証情報消費後に
MySQLがロールバックされた場合、
認証コードの再発行が必要となる。

### 19.2 第三者による先行登録

認証時にパスワードを確認することで、
登録時のパスワードを知らない第三者による
有効化を制限する。

ただし、未認証アカウントの先行登録問題を
完全に解決するものではない。

安全なアカウント復旧および再登録方針が必要である。

### 19.3 Rate Limiting

認証コード単位の失敗回数制限に加え、#52で再発行間隔・回数制限を実装した。
Issue #54で対象APIのIP・メールアドレス単位のRate Limitingを実装した。
ログインAPIの試行制限は#62で実装済みである。アカウント列挙およびタイミング差への追加対策は後続課題である。

- [認証関連API Rate Limiting設計・実装ガイド](rate-limiting.md)

### 19.4 トランザクション保持時間

MySQLの行ロックを保持した状態で、
パスワード照合およびRedisアクセスを実行する。

高負荷時のロック競合および
トランザクション保持時間については、
必要に応じて改善する。

### 19.5 同時実行テスト

同一会員に対する複数のメール認証リクエストを
並行して実行し、会員状態の整合性を検証する。

テストではExecutorServiceおよびCountDownLatchを利用し、
2つの認証リクエストを同時に開始する。

| 検証項目                 | 期待結果 |
| ------------------------ | -------- |
| 正常に完了するリクエスト | 1件      |
| 拒否されるリクエスト     | 1件      |
| 最終会員ステータス       | ACTIVE   |
| Redis認証コード検証回数  | 1回      |
| Redis認証情報            | 削除済み |
| メール認証完了日時       | 保存済み |

拒否されたリクエストについては、
AUTH_EMAIL_VERIFICATION_FAILEDを返却する。

同時実行制御にはMySQLのPESSIMISTIC_WRITEを利用する。

認証処理中に同一会員への別の認証リクエストが発生した場合、
先行するトランザクションが完了するまで
後続のトランザクションはロックの解放を待機する。

先行する認証処理が正常に完了した場合、
後続の認証処理ではACTIVE状態が確認され、
認証コードの検証を実行せずに処理を終了する。

なお、本テストは並行リクエストの処理結果を検証するものであり、
ロック待機時間や最大処理性能を計測するものではない。

### 19.6 Redis障害テスト

Redis接続障害およびコマンド実行時の
タイムアウトを想定したテストを実施する。

MockitoSpyBeanを利用して、
EmailVerificationServiceのverifyCodeメソッドから
以下の例外を意図的に発生させる。

- RedisConnectionFailureException
- QueryTimeoutException

| 検証項目          | 期待結果                              |
| ----------------- | ------------------------------------- |
| HTTP Status       | 503 Service Unavailableに対応する例外 |
| Error Code        | AUTH_VERIFICATION_UNAVAILABLE         |
| 会員ステータス    | PENDING                               |
| email_verified_at | NULL                                  |

Redis障害が発生した場合、
メール認証を成功として処理してはならない。

認証コード検証の結果を確認できない場合も、
会員の有効化を行わない。

なお、本テストは例外を模擬する方式であり、
Redisコンテナの停止や実際のネットワーク切断を
発生させる障害試験ではない。

### 19.7 MySQLロールバックテスト

Redis認証コード検証が成功した後、
MySQLトランザクションが失敗する場合の
データ整合性を検証する。

テストではTransactionSynchronizationを利用し、
beforeCommitの処理内でEntityManager.flush()を実行する。

会員ステータスのUPDATEが実行されたことを確認した後、
意図的に例外を発生させる。

```mermaid
sequenceDiagram
    participant T as TransactionService
    participant R as Redis
    participant D as MySQL

    T->>D: PENDING会員取得・行ロック
    T->>R: 認証コード検証
    R->>R: 認証情報削除
    R-->>T: SUCCESS

    T->>T: User.verifyEmail()
    T->>D: flush / UPDATE ACTIVE

    Note over T,D: コミット直前に例外を発生させる

    T->>D: Rollback
    D-->>T: PENDING状態に復元

    Note over R: 削除済み認証情報は復元されない
```

| 検証項目              | 期待結果   |
| --------------------- | ---------- |
| MySQLトランザクション | Rollback   |
| 会員ステータス        | PENDING    |
| email_verified_at     | NULL       |
| Redis認証情報         | 削除済み   |
| 認証成功レスポンス    | 返却しない |

MySQLとRedisは独立したデータストアであるため、
MySQLのロールバックによって
Redisの削除処理が取り消されることはない。

削除された認証コードの無条件な復元は行わない。

Issue #52で認証コード再発行・再送信APIを実装した。
会員がPENDING状態で、登録時のパスワードおよび再発行制限の条件を満たす場合は、
新しい認証コードを取得できる。消費済みコードの自動復元は行わない。
第三者による先行登録に対する安全な所有権回復は後続課題とする。

本テストはコミット直前の例外によるロールバックを
検証するものであり、DBサーバーの停止や
コミット応答の通信障害を再現するものではない。

### 19.8 トランザクション境界テスト

AuthService.verifyEmail()には、
Propagation.NEVERを設定している。

既存のトランザクション内から呼び出された場合、
IllegalTransactionStateExceptionが発生することを検証する。

| 検証項目                       | 期待結果 |
| ------------------------------ | -------- |
| 外部トランザクションからの実行 | 拒否     |
| 会員ステータス                 | PENDING  |
| email_verified_at              | NULL     |
| Redis認証情報                  | 維持     |

メール認証トランザクションの境界を明確にし、
意図しない外部トランザクションへの参加を防止する。

### 19.9 MySQL・Redis・Mailpit全体連携テスト

既存のSignupIntegrationTestを拡張し、
会員登録からメール認証完了までの
一連の処理を検証する。

以下のサービスをTestcontainersによって起動する。

| サービス | バージョン   |
| -------- | ------------ |
| MySQL    | 8.4.11       |
| Redis    | 8.4.9-alpine |
| Mailpit  | v1.33.1      |

検証フローは以下のとおりとする。

1. 会員登録APIを呼び出す。
2. HTTP 201 Createdを確認する。
3. PENDING会員情報を確認する。
4. ローカル認証情報を確認する。
5. Redisに保存された認証情報を確認する。
6. Mailpitに送信された認証メールを取得する。
7. メール本文から6桁の認証コードを取得する。
8. 認証コードとRedisのHMAC値の一致を確認する。
9. メールアドレス認証APIを呼び出す。
10. HTTP 200 OKを確認する。
11. ACTIVE会員情報を確認する。
12. email_verified_atの保存を確認する。
13. Redis認証情報の削除を確認する。
14. ローカル認証情報が維持されていることを確認する。
15. 使用済み認証コードの再利用が拒否されることを確認する。
16. 重複会員情報および追加メール送信が発生していないことを確認する。

```mermaid
flowchart TD
    A["会員登録API"] --> B["MySQL: PENDING"]
    B --> C["Redis: 認証情報保存"]
    C --> D["SMTP: 認証メール送信"]
    D --> E["Mailpit: メール受信"]
    E --> F["認証コード取得"]
    F --> G["メールアドレス認証API"]
    G --> H["パスワード検証"]
    H --> I["Redis: 認証コード検証・削除"]
    I --> J["MySQL: ACTIVE"]
    J --> K["認証完了日時保存"]
    K --> L["200 OK"]
```

本テストによって、既存の会員登録機能と
メールアドレス認証機能の連携を検証する。

### 19.10 テスト実行方法

テストを実行する前にDockerを起動する。

開発用Docker Compose環境を事前に起動する必要はない。

Testcontainersによってテスト専用のコンテナが起動される。

#### 入力値検証テスト

```bash
cd backend

./gradlew test \
  --tests "com.sisa.domain.auth.dto.request.VerifyEmailRequestTest"
```

#### トランザクションサービス単体テスト

```bash
./gradlew test \
  --tests "com.sisa.domain.auth.service.EmailVerificationTransactionServiceTest"
```

#### 認証サービス単体テスト

```bash
./gradlew test \
  --tests "com.sisa.domain.auth.service.AuthServiceTest"
```

#### Controllerテスト

```bash
./gradlew test \
  --tests "com.sisa.domain.auth.controller.AuthControllerTest"
```

#### Securityテスト

```bash
./gradlew test \
  --tests "com.sisa.global.security.SecurityConfigTest"
```

#### MySQL・Redis統合テスト

```bash
./gradlew test \
  --tests "com.sisa.domain.auth.service.EmailVerificationIntegrationTest"
```

#### MySQL・Redis・Mailpit全体連携テスト

```bash
./gradlew test \
  --tests "com.sisa.domain.auth.service.SignupIntegrationTest"
```

#### 全体ビルド

```bash
./gradlew spotlessCheck
./gradlew clean build
```

### 19.11 テスト実行結果

Issue #48のCommit 5完了時点における
バックエンド全体のテスト実行結果を以下に示す。

| 項目     | 結果 |
| -------- | ---: |
| Total    |  250 |
| Passed   |  250 |
| Failures |    0 |
| Errors   |    0 |
| Skipped  |    0 |
| 成功率   | 100% |

上記は2026年12月11日のローカル環境における
Gradleテスト実行結果である。

メールアドレス認証機能のみのテスト件数ではなく、
既存機能を含めたバックエンド全体の実行件数である。

GitHub Actionsでの実行結果については、
関連Pull RequestのCI結果を参照する。

### 19.12 テストレポート

Gradleのテスト実行結果は以下から確認する。

```text
backend/build/reports/tests/test/index.html
```

JUnit XML形式の実行結果：

```text
backend/build/test-results/test/
```

JaCoCo HTMLレポート：

```text
backend/build/reports/jacoco/test/html/index.html
```

JaCoCo XMLレポート：

```text
backend/build/reports/jacoco/test/jacocoTestReport.xml
```

テスト件数およびコードカバレッジは、
実際のレポートを基準に判断する。

テストの成功率100%は、
コードカバレッジ100%や
すべての障害ケースへの対応を意味するものではない。

---

## 20. 開発環境での動作確認

### 20.1 Docker Compose環境の起動

プロジェクトルートで以下のコマンドを実行する。

```bash
docker compose config --quiet

docker compose up -d --build --wait --wait-timeout 180

docker compose ps
```

Health Checkを実行する。

```bash
curl -i http://localhost:28080/api/health
```

期待するレスポンス：

```json
{
    "status": "UP"
}
```

既存のMySQLおよびRedisデータボリュームは維持する。

### 20.2 CSRFトークンの取得

```http
GET http://localhost:28080/api/auth/csrf
```

レスポンス例：

```json
{
    "headerName": "X-XSRF-TOKEN",
    "parameterName": "_csrf",
    "token": "<csrf-token>"
}
```

POSTリクエストでは以下のヘッダーを設定する。

```http
Content-Type: application/json
X-XSRF-TOKEN: <csrf-token>
```

レスポンスによって発行されたXSRF-TOKEN Cookieも
同時に送信する必要がある。

Cookieの値ではなく、
JSONレスポンス内のtokenをヘッダーに設定する。

CSRF検証に失敗した場合は、
HTTP 403 Forbiddenおよび
SECURITY_ACCESS_DENIEDが返却される。

### 20.3 会員登録

```http
POST http://localhost:28080/api/auth/signup
```

Request Body：

```json
{
    "email": "verification-test48@example.com",
    "password": "TestPassword123!",
    "displayName": "メール認証テスト"
}
```

期待するレスポンス：

```json
{
    "userId": 10,
    "email": "verification-test48@example.com",
    "displayName": "メール認証テスト",
    "status": "PENDING",
    "verificationDeliveryStatus": "SENT"
}
```

userIdは実際のレスポンスから取得する。

既に登録されているテスト用メールアドレスは使用せず、
必要に応じて新しいメールアドレスを使用する。

### 20.4 認証メールの確認

デフォルトのMailpit設定を利用する場合、
以下のURLへアクセスする。

```text
http://localhost:28025
```

対象のメールアドレス宛に送信された
認証メールを確認する。

メール本文に記載された6桁の認証コードを取得する。

認証コードの有効期限は発行時から5分間とする。

### 20.5 メール認証前のMySQL確認

```bash
docker compose exec mysql sh -c \
  'mysql -u "$MYSQL_USER" -p "$MYSQL_DATABASE"'
```

```sql
SELECT
    id,
    email,
    status,
    email_verified_at
FROM users
WHERE email = 'verification-test48@example.com';
```

期待する結果：

| 項目              | 値      |
| ----------------- | ------- |
| status            | PENDING |
| email_verified_at | NULL    |

### 20.6 メール認証前のRedis確認

```bash
docker compose exec redis sh -c \
  'REDISCLI_AUTH="$REDIS_PASSWORD" redis-cli'
```

```redis
HGETALL auth:email-verification:10

TTL auth:email-verification:10

EXISTS auth:email-verification:10
```

上記の10は実際のuserIdに置き換える。

期待する結果：

- codeHash：64文字の16進数
- attempts：0
- TTL：1〜300秒
- EXISTS：1

認証コードの平文はRedisに保存されない。

### 20.7 メールアドレス認証

```http
POST http://localhost:28080/api/auth/verify-email
```

Request Body：

```json
{
    "email": "verification-test48@example.com",
    "password": "TestPassword123!",
    "code": "012345"
}
```

codeには実際に受信した認証コードを設定する。

期待するレスポンス：

```json
{
    "userId": 10,
    "email": "verification-test48@example.com",
    "status": "ACTIVE",
    "emailVerifiedAt": "2026-12-11T11:30:00"
}
```

HTTP Status：200 OK

userIdおよびemailVerifiedAtは実際の実行結果によって異なる。

### 20.8 メール認証完了後のMySQL確認

```sql
SELECT
    id,
    email,
    status,
    email_verified_at
FROM users
WHERE email = 'verification-test48@example.com';
```

期待する結果：

| 項目              | 値           |
| ----------------- | ------------ |
| status            | ACTIVE       |
| email_verified_at | 認証完了日時 |

### 20.9 メール認証完了後のRedis確認

```redis
EXISTS auth:email-verification:10
```

期待する結果：

```text
(integer) 0
```

メール認証に成功した認証コードは、
Redisから削除される。

### 20.10 異常系の確認

| 検証項目           | HTTP Status | Error Code                          |
| ------------------ | ----------- | ----------------------------------- |
| 存在しない会員     | 400         | AUTH_EMAIL_VERIFICATION_FAILED      |
| 不正なパスワード   | 400         | AUTH_EMAIL_VERIFICATION_FAILED      |
| ACTIVE会員の再認証 | 400         | AUTH_EMAIL_VERIFICATION_FAILED      |
| 不正な認証コード   | 400         | AUTH_VERIFICATION_CODE_INVALID      |
| 認証コード期限切れ | 400         | AUTH_VERIFICATION_CODE_EXPIRED      |
| 認証失敗回数上限   | 429         | AUTH_VERIFICATION_ATTEMPTS_EXCEEDED |
| 不正な入力値       | 400         | COMMON_VALIDATION_FAILED            |
| CSRFトークン不正   | 403         | SECURITY_ACCESS_DENIED              |

認証コード期限切れおよび
最大認証失敗回数の確認には、
それぞれ異なるテスト用会員を使用する。

### 20.11 手動検証チェックリスト

- [ ] Docker Compose環境の正常起動
- [ ] Health Check成功
- [ ] CSRFトークン取得
- [ ] 会員登録API成功
- [ ] Mailpitでの認証メール受信
- [ ] MySQLのPENDING状態確認
- [ ] Redis認証情報の確認
- [ ] 不正なパスワードの拒否
- [ ] 不正な認証コードの拒否
- [ ] Redis認証失敗回数の増加
- [ ] 正常なメールアドレス認証
- [ ] MySQLのACTIVE状態確認
- [ ] email_verified_atの保存確認
- [ ] Redis認証情報の削除確認
- [ ] 使用済み認証コードの再利用拒否
- [ ] 認証失敗回数上限の確認
- [ ] 認証コード期限切れの確認
- [ ] CSRF検証の確認

各項目は実際の確認結果に基づいて更新する。

---

## 21. セキュリティ方針

### 21.1 認証情報の保護

以下の情報をAPIレスポンスやログに出力しない。

- パスワード
- パスワードハッシュ
- 認証コード
- 認証コードのHMAC値
- HMAC秘密鍵
- SMTP認証情報
- データベース接続パスワード

VerifyEmailRequestのtoString()を上書きし、
Recordの標準文字列表現による
機密情報の出力を防止する。

リクエストBodyのログ出力についても、
公開前に別途確認する必要がある。

### 21.2 パスワード検証

メールアドレス認証時には、
会員登録時に設定したパスワードも確認する。

パスワード検証には既存のPasswordEncoderを利用する。

パスワードが一致しない場合、
Redis認証コードの検証を実行しない。

これにより、不正なパスワードによるリクエストで
認証コードが消費されることを防止する。

ただし、パスワード確認のみでは
第三者による先行登録や
未認証アカウントの占有問題を完全には解決できない。

### 21.3 アカウント列挙対策

以下の場合には共通のエラーコードを返却する。

- 存在しないメールアドレス
- パスワード不一致
- ローカル認証情報なし
- ACTIVE会員
- SUSPENDED会員

```text
AUTH_EMAIL_VERIFICATION_FAILED
```

会員の存在有無や状態について、
個別のエラーメッセージを返却しない。

ただし、レスポンス時間の差異や
会員登録APIの409レスポンスなどによる
アカウント列挙の可能性は残っている。

公開前に追加対策を実装する。

### 21.4 認証コードの一回限りの使用

Redis Lua Scriptを利用して、
認証コードの検証と削除を原子的に実行する。

認証に成功したコードは削除し、
同一コードによる再認証を許可しない。

会員ステータスの確認および変更についても、
MySQLの行ロックによって同時実行を制御する。

### 21.5 認証失敗回数の管理

認証コードの最大失敗回数は5回とする。

5回目の認証失敗以降は、
正しい認証コードであっても認証を拒否する。

認証コードの検証に失敗した場合、
有効期限を延長しない。

認証コード単位の失敗回数制限は、
API単位のRate Limitingとは異なる。

Issue #52で再発行間隔・回数制限を実装した。
Issue #54でIP・メールアドレス単位のRate Limitingを実装した。ログインAPIの試行制限は#62で実装済みである。システム全体のメール送信制限は後続課題である。

### 21.6 CSRF対策

メールアドレス認証APIは未認証アクセスを許可する。

ただし、CSRF検証は無効化しない。

公開対象のAPIはHTTPメソッドおよびパスを指定する。

`/api/auth/**`全体へのアクセス許可は行わない。

### 21.7 公開環境への適用制限

現時点では以下の対策が完了していない。

- 安全な未認証アカウント復旧
- 第三者による先行登録への対策
- アカウント列挙への追加対策
- HTTPSおよび本番環境のCookie設定

必要なセキュリティ対策が完了するまでは、
開発・テスト環境での利用に限定する。

---

## 22. 制約事項

### 22.1 MySQLとRedis間の整合性

MySQLとRedisの更新処理は、
単一の分散トランザクションとして管理していない。

Redis認証コード削除後にMySQLの更新が
ロールバックされた場合、
PENDING会員に対する認証コードが存在しない状態となる。

この状態からの復旧には、
新しい認証コードの発行が必要となる。

### 22.2 トランザクション保持時間

メールアドレス認証処理では、
MySQLの行ロック取得後に以下の処理を実行する。

- ローカル認証情報取得
- BCryptパスワード検証
- Redis認証コード検証
- 会員ステータス更新

外部システムの応答時間やBCryptの処理時間によって、
トランザクション保持時間が長くなる可能性がある。

今後、負荷試験および必要に応じた最適化を実施する。

### 22.3 認証コード再発行

Issue #52で認証コード再発行・再送信APIを実装した。
会員がPENDING状態で、登録時のパスワードおよび再発行制限の条件を満たす場合は、
新しい認証コードを取得できる。消費済みコードの自動復元は行わない。
第三者による先行登録に対する安全な所有権回復は後続課題とする。

対象となる状況はコード期限切れ、認証失敗回数上限、認証コード消費後のDBロールバック、メール送信障害、コード紛失等である。
再発行間隔60秒、最初の再発行成功から1時間に最大3回の制限を設ける。

- [メール認証コード再発行・再送信設計書](email-verification-resend-flow.md)

### 22.4 認証完了日時

email_verified_atにはLocalDateTimeを使用する。

現行のEmailVerificationTransactionServiceでは
LocalDateTime.now()によって認証完了日時を取得する。

タイムゾーンおよび日時精度については、
本番環境への適用前に既存のJPA Auditing方針との
統一を検討する。

### 22.5 ログイン処理

メール認証成功時にJWTを発行しない。

メール認証とログインは独立した処理として管理する。

ログインAPIおよびトークン発行処理は、
後続Issueで実装する。

### 22.6 テスト範囲

実装したテストには以下が含まれる。

- 入力値検証
- 単体テスト
- MockMvcによるAPIテスト
- Spring Securityテスト
- MySQL・Redis統合テスト
- 並行認証リクエスト
- Redis障害を模擬したテスト
- DBコミット直前のロールバック
- Mailpitを含む全体連携テスト

ただし、以下については別途検証が必要である。

- 大規模な負荷試験
- 実際のネットワーク障害
- DBコミット結果が不明となる通信障害
- Redisサーバー停止・再起動時の動作
- 複数Backendインスタンスによる負荷試験
- 本番SMTPサービスとの連携
- セキュリティ侵入試験

---

## 23. 今回の実装対象外

Issue #48では以下の機能を実装対象外とする。

| 機能                                     | 状態            |
| ---------------------------------------- | --------------- |
| 認証コード再発行・再送信API              | #52で実装済み   |
| 再送信間隔の制限                         | #52で実装済み   |
| 再送信回数の制限                         | #52で実装済み   |
| API単位のRate Limiting | #54で実装済み |
| 未認証アカウントの安全な復旧             | 未実装          |
| メールアドレス・パスワードによるログイン | #62で実装済み |
| JWT Access Token | #56で内部基盤、#64で認証Filter実装済み |
| Redis Refresh Token | #60で内部基盤実装済み（公開更新API未実装） |
| Refresh Token Rotation                   | 未実装          |
| ログアウト                               | 未実装          |
| Google OAuth2 / OIDC（ID Tokenログイン） | #100で実装済み |
| Googleアカウント手動連携                 | 未実装          |
| フロントエンド認証画面                   | 本Issueの対象外 |

既存機能との整合性を維持しながら、
後続Issueで段階的に実装する。

---

## 24. 後続実装計画

| 順序 | 実装内容                                     |
| ---: | -------------------------------------------- |
|    1 | 認証コード再発行・再送信API（#52で実装済み） |
| 2 | 認証関連APIのRate Limiting（#54で実装済み） |
|    3 | 未認証アカウントの安全な復旧                 |
|    4 | アカウント列挙への対策                       |
|    5 | メールアドレス・パスワードによるログイン     |
|    6 | JWT Access Token発行                         |
|    7 | Redis Refresh Token管理                      |
|    8 | Refresh Token Rotation                       |
|    9 | ログアウト                                   |
|   10 | Google OAuth2 / OIDC認証                     |
|   11 | Googleアカウント手動連携                     |
|   12 | 会員・認証機能全体の統合テスト               |

実装順序は、セキュリティ上の要件および
チーム全体の開発進捗に応じて調整する。

---

## 25. 実装完了状況

### 25.1 APIおよびビジネスロジック

- [x] メールアドレス認証リクエストDTO
- [x] メールアドレス認証レスポンスDTO
- [x] 認証関連エラーコード
- [x] メールアドレス正規化
- [x] パスワード検証
- [x] 認証コード入力値検証
- [x] Redis認証コード検証
- [x] PENDING会員の状態確認
- [x] ACTIVEへの状態変更
- [x] メール認証完了日時の保存
- [x] 認証コードの一回限りの使用

### 25.2 トランザクションおよび同時実行制御

- [x] UserRepositoryの悲観的ロック
- [x] EmailVerificationTransactionService
- [x] MySQLトランザクション管理
- [x] JPA Dirty Checking
- [x] 同時認証リクエストの制御
- [x] Redis障害時の例外処理
- [x] MySQLロールバック時の状態維持
- [x] RedisとMySQL間の制約事項の明確化

### 25.3 Spring Security

- [x] メールアドレス認証APIのアクセス許可
- [x] HTTPメソッド単位のアクセス制御
- [x] CSRF検証の維持
- [x] 共通エラーレスポンスの利用

### 25.4 自動テスト

- [x] DTOバリデーションテスト
- [x] トランザクションサービス単体テスト
- [x] AuthService単体テスト
- [x] Controllerテスト
- [x] Securityテスト
- [x] MySQL・Redis統合テスト
- [x] 並行認証テスト
- [x] Redis障害模擬テスト
- [x] MySQLロールバックテスト
- [x] MySQL・Redis・Mailpit全体連携テスト
- [x] バックエンド全体250件のテスト成功

### 25.5 最終確認

- [ ] 開発用Docker Compose環境での最終動作確認
- [ ] PostmanによるAPI検証完了
- [ ] 関連ドキュメントの更新完了
- [ ] Pull Request作成
- [ ] GitHub Actions CI成功
- [ ] mainブランチへのマージ
- [ ] Issue #48のClose

---

## 26. 関連ドキュメント

- [README](../../README.md)
- [会員・認証データベース設計書](database-design.md)
- [会員・認証API設計書](api-design.md)
- [会員登録・メール認証連携設計書](signup-flow.md)
- [メール送信基盤 設定・利用ガイド](mail-setup.md)
- [メール認証コード管理基盤 設計・実装ガイド](email-verification.md)
- [メール認証コード再発行・再送信設計書](email-verification-resend-flow.md)

---

## 27. 関連ソースコード

### バックエンド

- [Authドメイン](../../backend/src/main/java/com/sisa/domain/auth/)
- [Userドメイン](../../backend/src/main/java/com/sisa/domain/user/)
- [Spring Security設定](../../backend/src/main/java/com/sisa/global/security/)
- [共通例外処理](../../backend/src/main/java/com/sisa/global/error/)
- [Redis Lua Script](../../backend/src/main/resources/redis/)

### テスト

- [Authドメインテスト](../../backend/src/test/java/com/sisa/domain/auth/)
- [Userドメインテスト](../../backend/src/test/java/com/sisa/domain/user/)
- [Securityテスト](../../backend/src/test/java/com/sisa/global/security/)
- [Testcontainers共通設定](../../backend/src/test/java/com/sisa/support/container/)

---

## 28. 関連Issue

| Issue | 内容                                              |
| ----- | ------------------------------------------------- |
| #26   | 会員・認証関連のデータベース設計および実装        |
| #34   | メールアドレス・パスワードによる会員登録APIの実装 |
| #37   | Spring MailおよびSMTPによるメール送信基盤の構築   |
| #39   | Redisを利用したメール認証コード管理機能の実装     |
| #43   | 会員登録APIとメール認証コード発行・送信処理の連携 |
| #46   | 依存関係更新後の動作検証および開発環境の整備      |
| #48   | メールアドレス認証APIおよび会員有効化機能の実装   |
| #52   | メール認証コード再発行および再送信APIの実装       |

---

## 29. 変更履歴

| 日付       | 内容                                         | 関連Issue |
| ---------- | -------------------------------------------- | --------- |
| 2026-12-11 | メールアドレス認証処理の設計書作成           | #48       |
| 2026-12-11 | トランザクションおよび同時実行制御方針の記録 | #48       |
| 2026-12-11 | バックエンド全体テスト250件の実行結果を記録  | #48       |
| 2026-12-11 | 再発行APIとの連携および同時実行制御を反映    | #52       |

## Issue #54による追加実装

メール認証APIにIP・メールアドレス単位のRate Limitingを追加した。業務処理前の制限で拒否された場合、認証コード、認証失敗回数および会員状態を変更しない。既存の認証コード失敗回数制限とは独立している。

- [認証関連API Rate Limiting設計・実装ガイド](rate-limiting.md)

Issue #62のLocalログインおよび試行制限の現行仕様：[Localログイン設計・実装ガイド](local-login.md)。本書の過去Issueのテスト結果・実装範囲は当時の記録として保持する。

<!-- issue64-docs:v1 -->

## Issue #100 補足

Google ID Tokenのメール所有権検証を経た新規Google会員はACTIVEとして作成する。Local会員登録のメール認証コード発行・検証フローを変更しない。同一メールの既存Local会員に自動連携しない。

詳細：[Google認証設計・実装ガイド](google-authentication.md)。

<!-- issue100-docs:v1 -->
