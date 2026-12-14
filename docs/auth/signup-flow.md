# 会員登録・メール認証連携設計書

## 1. 概要

| 項目         | 内容                                                               |
| ------------ | ------------------------------------------------------------------ |
| プロジェクト | Tsunagu-Work                                                       |
| 対象機能     | 会員登録・メール認証連携                                           |
| 関連Issue    | #34、#37、#39、#43、#48、#52                                       |
| 対象API      | POST /api/auth/signup                                              |
| 使用技術     | Spring Boot、Spring Security、JPA、MySQL、Redis、Spring Mail、SMTP |

本ドキュメントでは、
会員登録APIとRedisによるメール認証コード管理基盤、
SMTPによるメール送信基盤の連携設計について説明する。

会員登録処理と外部システムへのアクセスを分離し、
データの整合性および障害発生時の復旧可能性を考慮する。

## 2. 実装目的

以下の機能を一つの会員登録処理として連携する。

- メールアドレス・パスワードによる会員登録
- 会員情報およびローカル認証情報の保存
- 6桁のメール認証コード発行
- HMAC-SHA256による認証コードの保護
- Redisによる認証情報管理
- SMTPによる認証メール送信
- メール送信結果のAPIレスポンスへの反映

## 3. 実装範囲

### 3.1 対象

- 会員登録トランザクションの分離
- DBコミット完了後の認証コード発行
- 認証メール送信処理との連携
- Redis接続障害およびタイムアウト時の例外処理
- SMTP障害時の例外処理
- 会員登録レスポンスの拡張
- 単体テストおよび統合テスト

### 3.2 対象外

- メールアドレス認証API・会員有効化（#48で実装済み）
- 認証コード再発行・再送信API（#52で実装済み）
- API単位のレート制限（#54で実装済み）
- 永続的な再試行機構
- ログインおよびトークン発行
- Google OAuth2 / OIDC認証

## 4. システム構成

```mermaid
flowchart TD
    Client["Frontend / Client"]
    Security["Spring Security"]
    Controller["AuthController"]
    Auth["AuthService"]

    Client --> Security
    Security --> Controller
    Controller --> Auth

    Auth --> Signup["SignupTransactionService"]
    Signup --> UserRepo["UserRepository"]
    Signup --> CredentialRepo["LocalCredentialRepository"]

    UserRepo --> MySQL[("MySQL")]
    CredentialRepo --> MySQL

    Auth --> Initial["InitialEmailVerificationTransactionService"]
    Initial --> UserRepo
    Initial --> Verification["EmailVerificationService"]
    Verification --> Generator["VerificationCodeGenerator"]
    Verification --> Hasher["VerificationCodeHasher"]
    Verification --> VerificationRepo["EmailVerificationRepository"]
    VerificationRepo --> Redis[("Redis")]

    Auth --> VerificationMail["VerificationMailService"]
    VerificationMail --> Mail["MailService"]
    Mail --> Sender["JavaMailSender"]
    Sender --> SMTP["SMTP / Mailpit"]
```

AuthServiceはオーケストレーションを担当する。

各サービスはそれぞれ独立した責務を持ち、
AuthServiceによって実行順序を制御する。

## 5. クラスの責務

| クラス                                     | 責務                                          |
| ------------------------------------------ | --------------------------------------------- |
| AuthController                             | HTTPリクエストおよびレスポンス管理            |
| AuthService                                | 会員登録処理全体の管理                        |
| SignupTransactionService                   | 会員情報と認証情報のDB保存                    |
| SignupTransactionResult                    | DB保存処理の内部結果                          |
| SignupResponse                             | クライアント向けレスポンス                    |
| EmailVerificationService                   | 認証コード発行および検証                      |
| InitialEmailVerificationTransactionService | 初回発行時の状態確認、悲観的ロック、Redis発行 |
| EmailVerificationRepository                | Redis認証情報の管理                           |
| VerificationMailService                    | 認証メール通知                                |
| MailService                                | 共通SMTP送信処理                              |
| VerificationDeliveryStatus                 | メール送信状態の定義                          |

## 6. トランザクション設計

### 6.1 背景

MySQL、RedisおよびSMTPはそれぞれ独立したシステムである。

MySQLのローカルトランザクションによって、
Redisへの保存やSMTPによるメール送信まで
一括でロールバックすることはできない。

DBトランザクション内で外部システムへアクセスすると、
以下の問題が発生する可能性がある。

- DBロールバック後もRedisに認証情報が残る。
- DB登録に失敗した会員へ認証メールが送信される。
- 外部システムの応答待ちによってDBトランザクションが長時間維持される。
- データベース接続やロックの保持時間が増加する。

そのため、会員登録と初回発行のトランザクションを分離し、SMTP送信をトランザクション外に配置する。

### 6.2 採用方式

| 処理                 | トランザクション方針                            |
| -------------------- | ----------------------------------------------- |
| 会員登録             | MySQLトランザクション内                         |
| 初回発行・Redis保存  | 独立したMySQLトランザクション内（行ロック保持） |
| SMTP送信             | MySQLトランザクション外                         |
| Transactional Outbox | 将来の検討対象                                  |

### 6.3 トランザクション境界

SignupTransactionServiceでusersとlocal_credentialsを同一トランザクションに保存する。
会員登録のコミット完了後、InitialEmailVerificationTransactionServiceで独立した
トランザクションを開始し、対象会員の悲観的ロックを取得する。
会員IDおよびPENDING状態を確認し、ロック保持中にRedisへ初回認証情報を保存する。
関連Redis Keyが存在する場合は初回発行を拒否し、既存情報を上書きしない。
初回発行トランザクションが正常に終了した後にSMTP送信を行う。
AuthServiceにはPropagation.NEVERを設定し、既存トランザクション内からの呼び出しを禁止する。
MySQLのロールバックによってRedis更新を自動的に取り消すことはできない。

### 6.4 Spring Proxy

同一クラス内のメソッド呼び出しでは、
Spring Proxyによるトランザクション制御が
適用されない場合がある。

AuthService、SignupTransactionService、InitialEmailVerificationTransactionServiceを独立したSpring Beanとして管理する。

## 7. 正常処理フロー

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

## 8. 内部処理結果とAPIレスポンス

### 8.1 SignupTransactionResult

データベースへの保存結果を保持する内部Recordである。

| フィールド  | 型         |
| ----------- | ---------- |
| userId      | Long       |
| email       | String     |
| displayName | String     |
| status      | UserStatus |

データベース保存処理はメール送信状態に依存しない。

JPA Entityを外部システム処理に直接渡すのではなく、
必要な情報のみを内部Recordとして返却する。

### 8.2 SignupResponse

| フィールド                 | 型                         |
| -------------------------- | -------------------------- |
| userId                     | Long                       |
| email                      | String                     |
| displayName                | String                     |
| status                     | UserStatus                 |
| verificationDeliveryStatus | VerificationDeliveryStatus |

AuthServiceはDB保存結果とメール送信状態を組み合わせ、
最終的なAPIレスポンスを生成する。

### 8.3 メール送信状態

```java
public enum VerificationDeliveryStatus {
  SENT,
  NOT_SENT,
  NOT_CONFIRMED
}
```

| 状態          | 意味                                                            |
| ------------- | --------------------------------------------------------------- |
| SENT          | SMTP送信処理が正常に完了した                                    |
| NOT_SENT      | 初回発行拒否、Redis接続障害またはタイムアウトによりメール未送信 |
| NOT_CONFIRMED | メール送信処理の結果を確認できない                              |

SENTは最終的なメール配信完了を保証しない。

## 9. データ管理

### 9.1 MySQL

users：

- status = PENDING
- email_verified_at = NULL

local_credentials：

- user_idによる会員情報との関連付け
- BCryptによるパスワードハッシュの保存

oauth_accounts：

- ローカル会員登録時は作成しない。

### 9.2 Redis

Key：

```text
auth:email-verification:{userId}
```

Hash：

| Field    | 内容                  |
| -------- | --------------------- |
| codeHash | HMAC-SHA256の計算結果 |
| attempts | 認証失敗回数          |

TTLはデフォルト300秒とする。

認証コードの平文はRedisに保存しない。
初回発行時は`auth:email-verification:cooldown:{userId}`（60秒）を設定する。
再発行回数Keyは作成しない。

### 9.3 SMTP

DB保存結果に含まれる
正規化済みメールアドレスを送信先として使用する。

発行された認証コードを日本語メール本文に含める。

## 10. 障害処理方針

### 10.1 障害処理一覧

| 障害                     | DB               | Redis            | SMTP           | API応答             |
| ------------------------ | ---------------- | ---------------- | -------------- | ------------------- |
| 正常                     | PENDING作成      | 保存             | 送信成功       | 201 / SENT          |
| メール重複               | 既存情報維持     | 変更なし         | 未実行         | 409                 |
| DB保存失敗               | ロールバック     | 未実行           | 未実行         | 原則500             |
| 初回発行拒否             | 既存会員情報維持 | 上書きなし       | 未実行         | 201 / NOT_SENT      |
| Redis接続障害            | PENDING維持      | 状態未確定       | 未実行         | 201 / NOT_SENT      |
| Redisタイムアウト        | PENDING維持      | 状態未確定       | 未実行         | 201 / NOT_SENT      |
| SMTP送信障害             | PENDING維持      | 発行済み情報維持 | 結果未確認     | 201 / NOT_CONFIRMED |
| DBコミット後の内部エラー | PENDING維持      | 発生箇所に依存   | 発生箇所に依存 | 既存例外処理        |

### 10.2 Redis障害

以下の例外を対象とする。

- RedisConnectionFailureException
- QueryTimeoutException

認証コード発行処理が正常に完了していない場合、
メール送信処理は実行しない。

Redisコマンドのタイムアウトは、
コマンドが実行されなかったことを保証しない。

そのため、Redis内の保存状態を確定できない場合がある。

### 10.3 SMTP障害

MailServiceではメール送信処理に失敗した場合、
MAIL_SEND_FAILEDを持つBusinessExceptionを送出する。

AuthServiceは該当するエラーを
NOT_CONFIRMEDに変換する。

SMTPサーバーが既にメールを受理している
可能性があるため、発行済み認証情報は削除しない。

### 10.4 想定外の内部エラー

RuntimeExceptionやExceptionを一律に捕捉しない。

定義された外部システム障害以外の例外は、
既存の例外処理に伝播させる。

内部実装エラーを正常レスポンスに変換することを防止する。

## 11. 再試行および復旧方針

永続的な自動再試行機構は未実装である。
登録済みの会員を自動削除せず、会員登録APIの無条件な再実行を行わない。

Issue #52で認証コード再発行・再送信APIを実装した。
会員がPENDING状態で、登録時のパスワードおよび再発行制限の条件を満たす場合は、
新しい認証コードを取得できる。消費済みコードの自動復元は行わない。
第三者による先行登録に対する安全な所有権回復は後続課題とする。

## 12. 同時実行制御

同一メールアドレスに対する並行会員登録では、
MySQLのuk_users_email制約によって一意性を保証する。

事前の重複確認を複数のリクエストが通過した場合でも、
同一メールアドレスの会員情報は一件のみ登録される。

正常にコミットされた会員登録処理のみ、
認証コード発行およびメール送信処理を実行する。

初回発行、再発行、メール認証は同一会員レコードを悲観的ロックし、Redis Lua Scriptと合わせて競合を制御する。
初回発行が遅延した場合も既存情報を上書きせず、ACTIVE会員への初回発行を拒否する。

## 13. セキュリティ方針

- Spring SecurityによるCSRF検証を維持する。
- パスワードをBCryptによってハッシュ化する。
- 認証コードはSecureRandomによって生成する。
- 認証コードをHMAC-SHA256によって保護する。
- Redisに認証コードの平文を保存しない。
- 認証コードおよび秘密鍵をAPIレスポンスに含めない。
- 外部システム障害のログには認証コードや資格情報を含めない。
- HMAC秘密鍵を環境変数で管理する。
- PENDING会員を未認証状態として扱う。

## 14. フロントエンド連携

会員登録APIはverificationDeliveryStatusを返却する。

フロントエンドはHTTPステータスと
メール送信状態をそれぞれ判定する。

```mermaid
flowchart TD
    A["POST /api/auth/signup"] --> B{"HTTP Status"}

    B -- "201" --> C{"verificationDeliveryStatus"}
    B -- "409" --> D["登録済みメールの案内"]
    B -- "400" --> E["入力エラーの案内"]
    B -- "その他" --> F["エラーの案内"]

    C -- "SENT" --> G["メール送信完了の案内"]
    C -- "NOT_SENT" --> H["登録完了・メール未送信の案内"]
    C -- "NOT_CONFIRMED" --> I["登録完了・送信結果未確認の案内"]
```

会員登録APIを自動的に再実行しない。

認証コードの検証はIssue #48、再発行APIはIssue #52で提供する。フロントエンド画面は後続課題とする。

## 15. テスト設計

### 15.1 テスト構成

Issue #43実装時点のテストケース数：

| テストクラス                 | 種別               | 件数 |
| ---------------------------- | ------------------ | ---: |
| SignupTransactionServiceTest | 単体テスト         |    8 |
| AuthServiceTest              | 単体テスト         |    9 |
| AuthControllerTest           | APIテスト          |   18 |
| AuthServiceIntegrationTest   | MySQL統合テスト    |   11 |
| SignupIntegrationTest        | 全体連携統合テスト |    4 |
| 合計                         |                    |   50 |

上記はIssue #43実装時点の集計である。最新の件数はGradleレポートを参照する。

既存のSecurity、CSRF、パスワード検証、
メール送信および認証コード管理テストも維持する。

### 15.2 単体テスト

Mockitoを利用して各サービスの呼び出し順序、
例外処理およびAPIレスポンス生成を検証する。

正常時の処理順序は以下の通りである。

1. SignupTransactionService
2. InitialEmailVerificationTransactionService（内部でEmailVerificationServiceを呼び出す）
3. VerificationMailService

### 15.3 MySQL統合テスト

TestcontainersによってMySQLを起動する。

以下の項目を検証する。

- 会員情報および認証情報の保存
- BCryptパスワードハッシュ
- メールアドレスの正規化
- 重複会員登録の防止
- DBロールバック
- 同時会員登録
- DBコミット後の認証コード発行
- 既存トランザクション内での実行防止
- Redis障害時の会員情報維持
- SMTP障害時の会員情報維持

RedisおよびSMTPに関連するサービスはMockを使用する。

### 15.4 全体連携統合テスト

SignupIntegrationTestでは以下を利用する。

- SpringBootTest
- AutoConfigureMockMvc
- MySQL Testcontainer
- Redis Testcontainer
- Mailpit Testcontainer
- DynamicPropertyRegistrar

Mailpit専用コンテナは
本テストクラスのApplication Context内で管理する。

実際のMySQL保存処理、Redis認証コード管理処理、
SMTPメール送信処理を連携する。

| テスト     | 検証内容                                              |
| ---------- | ----------------------------------------------------- |
| 正常登録   | 会員情報、認証情報、Redis HMAC、TTL、実際の認証メール |
| 重複登録   | DB重複防止、Redis認証情報維持、追加メールなし         |
| DB保存失敗 | DBロールバック、Redis情報の未作成、メール未送信       |
| SMTP障害   | PENDING会員およびRedis認証情報の維持                  |

SMTP障害はJavaMailSenderのSpyによって
MailSendExceptionを発生させて検証する。

MockMvcを使用するため、
Nginxおよび実際のHTTPネットワーク通信を含む
完全なE2Eテストとは区別する。

### 15.5 HMACの一致確認

Mailpit HTTP APIを利用して
実際に受信した認証メールを取得する。

メール本文から6桁の認証コードを抽出し、
ユーザーIDと認証コードを使用してHMACを再計算する。

```text
HMAC-SHA256(secret, email-verification:v1:{userId}:{code})
```

再計算したHMACとRedisに保存されたHMACが
一致することを検証する。

## 16. テスト実行方法

Dockerを起動した状態で以下を実行する。

```bash
cd backend

./gradlew test \
  --tests "com.sisa.domain.auth.service.SignupIntegrationTest"

./gradlew spotlessCheck
./gradlew clean build
```

テストレポート：

```text
backend/build/reports/tests/test/index.html
```

JaCoCoレポート：

```text
backend/build/reports/jacoco/test/html/index.html
```

## 17. 現時点の制約事項

本方式はMySQL、RedisおよびSMTP間の
分散トランザクションを実現するものではない。

以下の制約事項が存在する。

- DBコミット直後にアプリケーションが停止すると、認証コード発行が実行されない場合がある。
- Redisへの保存完了後にアプリケーションが停止すると、メールが送信されない場合がある。
- SMTP送信結果を完全に確定できない場合がある。
- 永続的な自動再試行機構は存在しない。
- 再発行APIは#52、対象APIのIP・メールアドレス単位の制限は#54で実装済みである。ログインAPIの試行制限は#62で実装済みである。
- DBコミット後の通信切断や内部エラーによって、クライアントが会員登録結果を確認できない場合がある。

運用上の要件に応じて、
Transactional Outbox、メッセージキュー、
冪等性制御および再試行機構を検討する。

## 18. 後続実装

- 認証完了処理におけるMySQLとRedis間の整合性管理
- システム全体の認証メール送信数制限
- 未認証アカウントの安全な復旧
- 第三者による先行登録への対策
- アカウント列挙への対策
- Refresh Token公開更新API・Rotation・ログアウト（JWT認証FilterはIssue #64で実装済み）
- Google OAuth2 / OIDC認証

公開APIとして必要なセキュリティ対策が完了するまで、
本機能は開発・テスト環境での利用を前提とする。

## 19. 関連ドキュメント

- [README](../../README.md)
- [会員・認証データベース設計書](database-design.md)
- [会員・認証API設計書](api-design.md)
- [メール送信基盤 設定・利用ガイド](mail-setup.md)
- [メール認証コード管理基盤 設計・実装ガイド](email-verification.md)
- [メール認証コード再発行・再送信設計書](email-verification-resend-flow.md)

## 20. 関連Issue

- [#26 会員・認証関連のデータベース設計および実装](https://github.com/sisa-it-1/sisa_final_project/issues/26)
- [#34 メールアドレス・パスワードによる会員登録APIの実装](https://github.com/sisa-it-1/sisa_final_project/issues/34)
- [#37 Spring MailおよびSMTPによるメール送信基盤の構築](https://github.com/sisa-it-1/sisa_final_project/issues/37)
- [#39 Redisを利用したメール認証コード管理機能の実装](https://github.com/sisa-it-1/sisa_final_project/issues/39)
- [#43 会員登録APIとメール認証コード発行・送信処理の連携](https://github.com/sisa-it-1/sisa_final_project/issues/43)
- [#52 メール認証コード再発行および再送信APIの実装](https://github.com/sisa-it-1/sisa_final_project/issues/52)

## Issue #54による追加実装

会員登録APIにIP・メールアドレス単位のRate Limitingを追加した。制限確認は会員登録トランザクション前に実行する。制限超過や基盤障害時は会員登録とメール送信を行わない。既存のDBコミット後の発行・SMTP障害処理は変更しない。

- [認証関連API Rate Limiting設計・実装ガイド](rate-limiting.md)

Issue #62のLocalログインおよび試行制限の現行仕様：[Localログイン設計・実装ガイド](local-login.md)。本書の過去Issueのテスト結果・実装範囲は当時の記録として保持する。

<!-- issue64-docs:v1 -->
