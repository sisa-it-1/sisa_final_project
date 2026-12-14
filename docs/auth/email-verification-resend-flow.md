# メール認証コード再発行・再送信設計書

## 1. 基本情報

| 項目         | 内容                                                                |
| ------------ | ------------------------------------------------------------------- |
| プロジェクト | Tsunagu-Work                                                        |
| 対象機能     | メール認証コード再発行・再送信                                      |
| 関連Issue    | #52                                                                 |
| 作成日       | 2026-12-11                                                          |
| 開発対象     | Backend                                                             |
| 対象API      | POST /api/auth/resend-verification-code                             |
| 実装状態     | 実装済み                                                            |
| 使用技術     | Spring Boot、Spring Security、MySQL、Redis、Lua Script、Spring Mail |

## 2. 概要・目的

PENDING会員が登録時のメールアドレスおよびパスワードを利用して、
新しい認証コードを取得し、認証メールを再送信できるようにする。

- 認証コードの期限切れ、紛失、認証失敗回数上限到達からの復旧
- 認証メール送信障害後の再発行
- 認証コード消費後のDBロールバック時の認証継続
- 旧コードの無効化および再発行の濫用抑制
- 初回発行、再発行、メール認証の同時実行制御

## 3. 実装範囲

### 3.1 対象

- 再発行API、入力値検証、会員状態確認、パスワード照合
- MySQL悲観的ロック、Redis Lua Script、HMAC-SHA256
- 再発行間隔・回数制限、Fixed Window、SMTP再送信
- Spring Security・CSRF、共通例外処理、単体・統合テスト

### 3.2 対象外

- API単位・IP単位・メールアドレス単位のRate Limiting（#54で実装済み）
- ログインAPI固有のパスワード試行回数制限（本Issueの対象外、#62で実装済み）
- システム全体のメール送信量制限
- 第三者による先行登録、安全な所有権回復、未認証アカウント再登録
- アカウント列挙・タイミング差への追加対策
- 非同期送信、永続的な再試行、Transactional Outbox、Redis Cluster
- ログイン、JWT、OAuth2/OIDC、フロントエンド画面、パスワード再設定

## 4. 機能仕様

| 項目                   | 内容                                              |
| ---------------------- | ------------------------------------------------- |
| 認証コード             | ASCII数字6桁（先頭の0を含む）                     |
| 生成                   | SecureRandom                                      |
| 保護                   | HMAC-SHA256                                       |
| コード有効期限         | 5分                                               |
| 最大認証失敗回数       | 5回                                               |
| 再発行間隔             | 60秒                                              |
| 再発行制限期間         | 1時間（最初の再発行成功から）                     |
| 最大再発行回数         | 制限期間内に3回                                   |
| 制限方式               | Fixed Window                                      |
| 最大コード生成試行回数 | 5回（重複時の再生成）                             |
| 再発行対象             | ローカル認証情報があるPENDING会員                 |
| 再発行成功時           | 現在のコードを無効化、失敗回数・コードTTLを初期化 |
| 会員状態               | PENDINGを維持                                     |

会員が存在し、PENDINGであり、ローカル認証情報が存在し、パスワードが一致し、
再発行間隔および回数の条件を満たす場合のみ再発行できる。
会員情報・状態・認証情報・パスワード不正は同一のエラーとする。
初回発行は再発行回数に含めず、Cooldownのみ設定する。
再発行回数はRedisへの書き込みが成功した時点で消費し、SMTP障害によって復元しない。

## 5. API仕様

### 5.1 リクエスト

POST `/api/auth/resend-verification-code`、Content-Type: application/json。
ログイン不要。有効なCSRF Cookieとトークンが必要である。

```json
{
    "email": "user@example.com",
    "password": "TestPassword123!"
}
```

| フィールド | 必須 | 制約                                                                           |
| ---------- | ---- | ------------------------------------------------------------------------------ |
| email      | 必須 | 正規化後のメール形式、ASCII 0x21–0x7E、最大254文字                             |
| password   | 必須 | 8コードポイント以上、UTF-8で72バイト以下、空白のみ・NUL・不正なUTF-8表現は不可 |

User.normalizeEmail()、ValidPasswordおよびPasswordEncoder.matches()を利用する。
パスワードを正規化しない。

### 5.2 正常応答

HTTP 200 OK

```json
{
    "userId": 1,
    "email": "user@example.com",
    "status": "PENDING",
    "verificationDeliveryStatus": "SENT"
}
```

| 状態          | 意味                                                 |
| ------------- | ---------------------------------------------------- |
| SENT          | SMTP送信処理が正常に完了した（最終配送を保証しない） |
| NOT_CONFIRMED | SMTP送信結果を確認できない                           |

再発行APIではNOT_SENTを正常応答として返却しない。
パスワード、パスワードハッシュ、コード、HMAC、Access Token、Refresh Tokenを返却しない。

### 5.3 エラー応答

| HTTP | Error Code                              | 条件                                                 |
| ---: | --------------------------------------- | ---------------------------------------------------- |
|  400 | AUTH_VERIFICATION_RESEND_FAILED         | 会員なし、対象外状態、認証情報なし、パスワード不一致 |
|  400 | COMMON_VALIDATION_FAILED                | 入力値検証失敗                                       |
|  400 | COMMON_MALFORMED_JSON                   | JSON不正                                             |
|  403 | SECURITY_ACCESS_DENIED                  | CSRF検証失敗                                         |
|  429 | AUTH_VERIFICATION_RESEND_COOLDOWN       | 再発行間隔制限                                       |
|  429 | AUTH_VERIFICATION_RESEND_LIMIT_EXCEEDED | 再発行回数制限                                       |
|  503 | AUTH_VERIFICATION_UNAVAILABLE           | Redis接続障害・タイムアウト                          |
|  500 | COMMON_INTERNAL_SERVER_ERROR            | 想定外の内部エラー                                   |

```json
{
    "type": "about:blank",
    "title": "Too Many Requests",
    "status": 429,
    "detail": "Please wait before requesting another verification code.",
    "instance": "/api/auth/resend-verification-code",
    "code": "AUTH_VERIFICATION_RESEND_COOLDOWN"
}
```

回数制限エラーのdetailは `The maximum number of verification code resend requests has been exceeded.` とする。
既存の再発行間隔・回数制限にはRetry-Afterを設定しない。Issue #54のAUTH_RATE_LIMIT_EXCEEDEDにはRetry-Afterを設定する。

## 6. クラス構成

| クラス                                                 | 責務                                            |
| ------------------------------------------------------ | ----------------------------------------------- |
| AuthController                                         | HTTPリクエスト・入力値検証・応答                |
| AuthService                                            | トランザクション処理とSMTP送信の制御            |
| ResendVerificationRequest / ResendVerificationResponse | API DTO                                         |
| InitialEmailVerificationTransactionService             | 初回発行時の会員状態確認、行ロック              |
| InitialVerificationCodeUnavailableException            | 初回発行拒否を表す内部例外                      |
| EmailVerificationResendTransactionService              | 会員確認、パスワード照合、行ロック、Redis再発行 |
| ResendVerificationTransactionResult                    | トランザクション内部結果                        |
| EmailVerificationService                               | コード生成、HMAC計算、再発行結果の処理          |
| EmailVerificationRepository                            | Redis Lua Script実行                            |
| VerificationResendResult                               | Redis再発行結果の定義                           |
| EmailVerificationProperties                            | TTL、回数、間隔、秘密鍵の設定                   |
| VerificationMailService / MailService                  | 認証メール構成、SMTP送信                        |
| AuthErrorCode / SecurityConfig                         | エラーおよびアクセス制御                        |

## 7. Redisデータ設計

| Key                                             | 型     | 内容               | TTL    |
| ----------------------------------------------- | ------ | ------------------ | ------ |
| `auth:email-verification:{userId}`              | Hash   | codeHash、attempts | 300秒  |
| `auth:email-verification:cooldown:{userId}`     | String | 1                  | 60秒   |
| `auth:email-verification:resend-count:{userId}` | String | 再発行回数         | 3600秒 |

初回発行と再発行の成功時にコードTTLとCooldownを設定する。
再発行回数Keyは最初の再発行成功時にのみTTLを設定する。
2回目以降はINCRで加算し、TTLは延長しない。
コードの削除や期限切れによってCooldownおよび再発行回数は初期化されない。

### 7.1 Fixed Windowの例

| 時刻  | 処理                   | 再発行回数 |
| ----- | ---------------------- | ---------: |
| 10:00 | 初回発行               |          0 |
| 10:01 | 1回目の再発行成功      |          1 |
| 10:15 | 2回目の再発行成功      |          2 |
| 10:40 | 3回目の再発行成功      |          3 |
| 10:45 | 回数制限による拒否     |          3 |
| 11:01 | 制限期間満了           |          0 |
| 11:02 | 新しい期間で再発行成功 |          1 |

再発行間隔は制限期間とは独立して管理する。

## 8. Redis Lua Script

### 8.1 初回発行（issue-verification-code.lua）

関連する3 Keyのいずれかが存在する場合は初回発行を拒否する。
正常時はHMAC、attempts=0、コードTTLおよびCooldownを設定する。
再発行回数Keyは作成しない。

| 戻り値 | 意味         |
| -----: | ------------ |
|      0 | 初回発行拒否 |
|      1 | 初回発行成功 |

### 8.2 再発行（resend-verification-code.lua）

1. 入力値・設定値を検証する。
2. Cooldownを確認する。
3. 再発行回数制限を確認する。
4. 現在の認証情報の型・値・TTLを確認する。
5. 現在保存されているHMACとの重複を確認する。
6. 新しいHMACとattempts=0を保存し、コードTTLを再設定する。
7. Cooldownを設定する。
8. 回数Keyを新規作成またはINCRする。

| 戻り値 | VerificationResendResult |
| -----: | ------------------------ |
|      0 | SUCCESS                  |
|      1 | DUPLICATE_CODE           |
|      2 | COOLDOWN                 |
|      3 | LIMIT_EXCEEDED           |

Cooldownを回数制限より先に判定する。
制限拒否および重複時に既存コード、失敗回数、TTL、制限情報を変更しない。
不正データは検証対象となった時点で変更前にエラーを返す。
Lua Scriptの原子的実行は実行途中のエラーの自動ロールバックを意味しない。
現在のコードとの重複時は最大5回まで生成を試行し、重複では回数を消費しない。
失効・削除済みの過去のすべてのコードを記録する方式ではない。

### 8.3 認証（verify-email-code.lua）

認証成功時に認証情報Hashを削除する。
Cooldownおよび回数Keyは削除しない。認証失敗時にコードTTLを延長しない。

## 9. トランザクションおよび処理フロー

AuthService.resendVerificationCode()はPropagation.NEVERを指定する。
EmailVerificationResendTransactionServiceは@Transactionalで対象会員の行ロックを取得する。
会員状態とパスワードの照合、Redis再発行は行ロックの保持中に実行する。
トランザクション終了後にSMTPを実行し、SMTP通信中にDBの行ロックを保持しない。

```mermaid
sequenceDiagram
    participant C as Client
    participant A as AuthController
    participant S as AuthService
    participant T as EmailVerificationResendTransactionService
    participant D as MySQL
    participant R as Redis
    participant M as VerificationMailService
    C->>A: POST resend-verification-code (CSRF)
    A->>A: Bean Validation
    A->>S: resendVerificationCode(request)
    S->>T: resendVerificationCode(email, password)
    T->>D: Begin / SELECT FOR UPDATE
    T->>T: Check PENDING and password
    alt Invalid user or password
        T-->>S: BusinessException
        S-->>C: 400
    else Valid user
        T->>R: Execute resend Lua Script
        alt Cooldown or count limit
            R-->>T: Rejected
            T-->>S: BusinessException
            S-->>C: 429
        else Redis connection failure or timeout
            R-->>T: Infrastructure error
            T-->>S: BusinessException
            S-->>C: 503
        else Resend succeeds
            R-->>T: SUCCESS
            T->>D: Commit
            T-->>S: ResendVerificationTransactionResult
            S->>M: sendVerificationCode(email, code)
            alt SMTP succeeds
                M-->>S: Success
                S-->>C: 200 / SENT
            else MAIL_SEND_FAILED
                M-->>S: BusinessException
                S-->>C: 200 / NOT_CONFIRMED
            end
        end
    end
```

想定外の内部例外は共通例外処理に委譲する。

## 10. 同時実行制御

| 先行処理       | 後続処理           | 結果                     |
| -------------- | ------------------ | ------------------------ |
| 再発行成功     | 同時再発行         | Cooldownにより拒否       |
| メール認証成功 | 再発行             | ACTIVEとして拒否         |
| 再発行成功     | 旧コードによる認証 | 無効コードとして拒否     |
| 再発行成功     | 遅延した初回発行   | 既存情報を上書きせず拒否 |
| 初回発行成功   | 同時再発行         | Cooldownにより拒否       |

対象会員の状態確認は同一のMySQL会員レコードを悲観的ロックして行う。
既にACTIVEとなった会員への初回発行および再発行を拒否する。

## 11. 障害処理および整合性

| 障害                        | MySQL                              | Redis                      | SMTP       | 応答                |
| --------------------------- | ---------------------------------- | -------------------------- | ---------- | ------------------- |
| 会員情報不正                | 変更なし                           | 変更なし                   | 未実行     | 400                 |
| 再発行制限                  | 変更なし                           | 変更なし                   | 未実行     | 429                 |
| Redis接続障害・タイムアウト | PENDING維持                        | 状態未確定の場合あり       | 未実行     | 503                 |
| Redis更新後のDB障害         | 既存状態維持（ロールバック確定時） | 更新が残る場合あり         | 未実行     | 原則500             |
| SMTP障害                    | PENDING維持                        | 新しいコードおよび制限維持 | 結果未確認 | 200 / NOT_CONFIRMED |

MySQL、Redis、SMTP間で分散トランザクションを構成しない。
DBロールバックによってRedisの更新を自動的に取り消さない。
Redisへの書き込み結果が不明な場合はSMTP送信しない。
消費された旧コードを無条件に復元せず、再発行条件を満たす場合に復旧を案内する。
SMTPによるメールの到着順序は保証しない。

## 12. データベースおよび環境設定

MySQLの既存users、local_credentialsを利用し、新規Flywayマイグレーションは追加しない。
再発行によって会員状態、パスワードハッシュ、認証完了日時を更新しない。

application.yaml:

```yaml
app:
    auth:
        email-verification:
            ttl: 5m
            max-attempts: 5
            hmac-secret: ${EMAIL_VERIFICATION_HMAC_SECRET}
            resend-cooldown: 60s
            resend-window: 1h
            max-resends: 3
```

EmailVerificationPropertiesで設定を管理し、時間設定は1ms以上、回数は正の値を必要とする。
既存のHMAC秘密鍵およびSMTP設定を継続利用する。新規環境変数は追加しない。

## 13. Spring Securityおよびセキュリティ方針

- POST `/api/auth/resend-verification-code`のみを個別に許可し、CSRF検証を維持する。
- `/api/auth/**`全体を公開しない。
- コード平文をRedisやAPIレスポンスに含めない。HMAC秘密鍵をソースに保存しない。
- リクエストDTOおよび内部結果のtoString()を保護する。
- 対象会員不正時に共通エラーを返す。ただし処理時間差は完全には排除しない。
- IP・メールアドレス単位のRate Limitingは#54で実装済みである。安全な所有権回復などの追加対策が完了するまでは開発・テスト環境に限定する。

## 14. テスト設計

### 14.1 テストクラス

| テストクラス                                   | 検証内容                                           |
| ---------------------------------------------- | -------------------------------------------------- |
| EmailVerificationPropertiesTest                | 設定値の検証                                       |
| ResendVerificationRequestTest                  | リクエストDTOの入力値検証                          |
| EmailVerificationRepositoryTest                | Lua Scriptの戻り値、入力値、例外処理               |
| EmailVerificationServiceTest                   | 認証コード生成、再発行、障害処理                   |
| InitialEmailVerificationTransactionServiceTest | 初回発行対象および会員状態の確認                   |
| EmailVerificationResendTransactionServiceTest  | 会員情報、パスワード、処理順序                     |
| AuthServiceTest                                | 再発行処理およびメール送信結果                     |
| AuthControllerTest                             | HTTPレスポンスおよび入力値検証                     |
| SecurityConfigTest                             | APIアクセス制御およびCSRF検証                      |
| EmailVerificationServiceIntegrationTest        | 実Redis、TTL、Fixed Window、不正データ、同時再発行 |
| AuthServiceIntegrationTest                     | 会員登録後のトランザクション境界                   |
| EmailVerificationResendIntegrationTest         | MySQL・Redis連携、状態検証、同時実行、障害処理     |
| SignupIntegrationTest                          | MySQL・Redis・Mailpit全体連携、SMTP障害            |

### 14.2 主な検証項目

- 正常な認証コード再発行
- リクエストDTOの入力値検証
- 存在しない会員への再発行拒否
- パスワード不一致時の再発行拒否
- ACTIVE・SUSPENDED会員への再発行拒否
- ローカル認証情報が存在しない場合の再発行拒否
- 再発行時の旧認証コード無効化
- 認証失敗回数の初期化
- 認証コードTTLの再設定
- 再発行間隔制限
- Fixed Window方式による再発行回数制限
- 制限期間満了後の再発行
- 再発行拒否時のRedis状態維持
- 不正なRedisデータへの防御処理
- 同一会員への同時再発行
- メール認証と再発行の競合制御
- 初回発行と再発行の競合制御
- Redis接続障害およびタイムアウト
- Redis更新後のDBコミット直前の障害
- SMTP送信障害時の認証情報維持
- SMTP送信時のトランザクション境界
- Spring SecurityおよびCSRF検証
- Mailpitによる認証メール受信
- 会員登録から再発行、会員有効化までの全体連携

### 14.3 テスト方式

単体テストではJUnitおよびMockitoを利用する。

統合テストではTestcontainersによって
MySQL、RedisおよびMailpitを起動する。

Redis統合テストでは実際のRedisコンテナを利用し、
Lua Script、TTL、再発行回数制限および
同時実行時の整合性を検証する。

MySQL・Redis統合テストでは、
悲観的ロックによる同時実行制御、
会員状態および認証情報の整合性を検証する。

Mailpit統合テストでは、
実際のSMTP送信およびメール受信を検証する。

Redis接続障害、タイムアウトおよびSMTP障害は
例外注入によって再現する。

DB障害はコミット直前の例外によって再現する。

実際のサーバー停止やネットワーク切断による
障害試験とは区別する。

### 14.4 テスト実行

バックエンド全体のビルドおよびテスト：

```bash
cd backend

./gradlew spotlessCheck
./gradlew clean build jacocoTestReport
```

再発行関連の統合テスト：

```bash
./gradlew test \
  --tests "com.sisa.domain.auth.service.EmailVerificationResendIntegrationTest" \
  --tests "com.sisa.domain.auth.service.EmailVerificationServiceIntegrationTest" \
  --tests "com.sisa.domain.auth.service.SignupIntegrationTest"
```

統合テストの実行にはDockerが必要である。

開発用Docker Compose環境を事前に起動する必要はない。

### 14.5 テストレポート

JUnitテストレポート：

`backend/build/reports/tests/test/index.html`

JaCoCo HTMLレポート：

`backend/build/reports/jacoco/test/html/index.html`

JaCoCo XMLレポート：

`backend/build/reports/jacoco/test/jacocoTestReport.xml`

最新のテスト件数およびカバレッジについては、
GradleのテストレポートおよびPRのCI結果を参照する。

### 14.6 テスト実行結果

2026-12-11、Issue #52の実装完了後に
バックエンドの全テストを実行した。

| 項目           |      結果 |
| -------------- | --------: |
| Total          |       411 |
| Passed         |       411 |
| Failures       |         0 |
| Skipped        |         0 |
| 成功率         |      100% |
| テスト実行時間 | 1m 23.74s |

Issue #48完了時点の250件と比較して、
バックエンド全体のテスト件数は161件増加した。

### 14.7 関連テストクラスの実行結果

| テストクラス                                   | 件数 | 失敗 | Skip | 成功率 |
| ---------------------------------------------- | ---: | ---: | ---: | -----: |
| EmailVerificationPropertiesTest                |   14 |    0 |    0 |   100% |
| ResendVerificationRequestTest                  |   12 |    0 |    0 |   100% |
| EmailVerificationRepositoryTest                |   26 |    0 |    0 |   100% |
| EmailVerificationServiceTest                   |   21 |    0 |    0 |   100% |
| InitialEmailVerificationTransactionServiceTest |    6 |    0 |    0 |   100% |
| EmailVerificationResendTransactionServiceTest  |   12 |    0 |    0 |   100% |
| AuthServiceTest                                |   22 |    0 |    0 |   100% |
| AuthControllerTest                             |   54 |    0 |    0 |   100% |
| SecurityConfigTest                             |   22 |    0 |    0 |   100% |
| EmailVerificationServiceIntegrationTest        |   43 |    0 |    0 |   100% |
| EmailVerificationResendIntegrationTest         |   19 |    0 |    0 |   100% |
| AuthServiceIntegrationTest                     |   11 |    0 |    0 |   100% |
| SignupIntegrationTest                          |    7 |    0 |    0 |   100% |
| 合計                                           |  269 |    0 |    0 |   100% |

上記の集計はIssue #52に直接関連する
13クラスのテスト実行結果である。

既存機能の回帰テストも含まれるため、
すべてがIssue #52で新規追加されたテストではない。

バックエンド全体では411件のテストが成功した。

### 14.8 コードカバレッジ

2026-12-11、JaCoCoを利用して
バックエンド全体のコードカバレッジを計測した。

| 項目                 | カバー済み | 全体 | 未実行 | カバレッジ |
| -------------------- | ---------: | ---: | -----: | ---------: |
| Instruction Coverage |       2154 | 2207 |     53 |     97.60% |
| Branch Coverage      |        144 |  155 |     11 |     92.90% |
| Line Coverage        |        479 |  494 |     15 |     96.96% |
| Method Coverage      |        122 |  124 |      2 |     98.39% |
| Class Coverage       |         50 |   50 |      0 |    100.00% |

全体のカバレッジ率は実行済み件数と全体件数から
小数点以下第2位まで算出している。

### 14.9 パッケージ別コードカバレッジ

| パッケージ                        | Instruction Coverage | Branch Coverage |
| --------------------------------- | -------------------: | --------------: |
| com.sisa.domain.auth.repository   |                 100% |            100% |
| com.sisa.domain.auth.config       |                 100% |            100% |
| com.sisa.domain.auth.validation   |                 100% |            100% |
| com.sisa.domain.auth.controller   |                 100% |             N/A |
| com.sisa.domain.auth.dto.response |                 100% |             N/A |
| com.sisa.domain.auth.entity       |                 100% |             N/A |
| com.sisa.domain.auth.error        |                 100% |             N/A |
| com.sisa.domain.auth.service      |                  99% |             95% |
| com.sisa.domain.auth.verification |                  96% |            100% |
| com.sisa.domain.auth.dto.request  |                  96% |            100% |

パッケージ単位のカバレッジ率は
JaCoCo HTMLレポートの表示値を記載している。

EmailVerificationRepositoryについては、
Instruction CoverageおよびBranch Coverageの
両方で100%を達成した。

### 14.10 テスト結果の評価および注意事項

認証コード再発行機能について、
正常系、異常系、同時実行制御、
外部システム障害および既存機能の回帰を検証した。

バックエンド全体の411件のテストが成功し、
認証関連パッケージにおいて高いコードカバレッジを確認した。

ただし、コードカバレッジは
すべての不具合やセキュリティ上の問題が
存在しないことを保証するものではない。

JaCoCoはJavaバイトコードのカバレッジを計測するため、
Redis Lua Scriptのカバレッジを直接計測しない。

Lua Scriptについては、
実際のRedisコンテナを利用した統合テストによって
動作を検証している。

本結果は2026-12-11時点の
ローカル開発環境における実行結果である。

最新の実行結果については、
GradleのテストレポートおよびGitHub Actionsを参照する。

## 15. 開発環境での動作確認

```bash
docker compose up -d --build --wait --wait-timeout 180
docker compose ps
curl -i http://localhost:28080/api/health
```

| 接続先   | URL                                  |
| -------- | ------------------------------------ |
| API      | http://localhost:28080               |
| CSRF取得 | http://localhost:28080/api/auth/csrf |
| Mailpit  | http://localhost:28025               |

デフォルトの開発環境設定を前提とする。
GET `/api/auth/csrf`のCookie（XSRF-TOKEN）を維持し、JSONレスポンス内のtokenを
headerName（通常はX-XSRF-TOKEN）で指定されたヘッダーに設定する。Cookieの値をヘッダーにコピーしない。

1. POST `/api/auth/signup`で新規登録し、201 / PENDINGとMailpitの初回コードを確認する。
2. 初回発行から60秒以内に再発行し、429 / AUTH_VERIFICATION_RESEND_COOLDOWNを確認する。
3. 60秒経過後に再発行し、200 / PENDING / SENTおよび新しいメールを確認する。
4. POST `/api/auth/verify-email`で旧コードが拒否され、新コードでACTIVEとなることを確認する。
5. ACTIVE会員、パスワード不一致およびCSRFなしのリクエストが拒否されることを確認する。

会員登録のリクエスト例：

```json
{
    "email": "resend-test52@example.com",
    "password": "TestPassword123!",
    "displayName": "再発行テスト"
}
```

再発行はemailとpasswordのみを送信し、メール認証はemail、password、codeを送信する。
コードは実際のMailpitの受信値を使用する。テスト用の未登録メールアドレスを使用する。

```sql
SELECT id, email, status, email_verified_at
FROM users
WHERE email = 'resend-test52@example.com';
```

Redis CLI（42は対象会員IDに置き換える）：

```text
HGETALL auth:email-verification:42
PTTL auth:email-verification:42
GET auth:email-verification:cooldown:42
PTTL auth:email-verification:cooldown:42
GET auth:email-verification:resend-count:42
PTTL auth:email-verification:resend-count:42
```

機密情報をIssue、PR、ログ、スクリーンショットに貼り付けない。

### 手動検証チェックリスト

- [ ] CSRFトークン取得
- [ ] 会員登録成功および初回メール受信
- [ ] 初回発行直後の再発行拒否
- [ ] Cooldown満了後の再発行成功
- [ ] 新しいメール受信および再発行回数加算
- [ ] 再発行直後のPENDING維持
- [ ] 旧コード拒否、新コードによる認証成功
- [ ] ACTIVE会員の再発行拒否
- [ ] パスワード不一致およびCSRF欠落の拒否

## 16. フロントエンド連携

| 結果                 | 推奨する画面処理                       |
| -------------------- | -------------------------------------- |
| 200 / SENT           | 新しいメールの確認を案内する           |
| 200 / NOT_CONFIRMED  | 送信結果未確認を案内する               |
| 400                  | 入力情報・会員状態に応じた一般的な案内 |
| 403                  | CSRFトークンおよびCookieを確認する     |
| 429 / COOLDOWN       | 時間をおいて再操作するよう案内         |
| 429 / LIMIT_EXCEEDED | 制限期間経過後の操作を案内             |
| 503                  | 一時的なサービス障害を案内             |
| 500                  | 一般的なエラーを案内                   |

パスワードや認証コードを永続的に保存しない。通信障害時に無条件で自動再試行しない。
フロントエンドのボタン制御はサーバー側の制限を代替しない。

## 17. 制約事項・後続課題

- MySQL、Redis、SMTP間の完全な原子性を保証しない。
- SMTP到着順序を保証せず、現在保存されている認証情報に対応するコードのみ検証する。
- 対象APIのIP・メールアドレス単位のRate Limitingは#54で実装済みである。ログインAPIの試行制限は#62で実装済みである。システム全体のメール送信量制限は未実装である。
- パスワード照合は第三者による先行登録の問題を完全には解決しない。
- アカウント列挙やタイミング差への追加対策が必要である。
- 現時点では単一Redisを前提とする。Cluster化では複数Keyのハッシュスロットを再検討する。
- パスワード照合およびRedisアクセス中の行ロックにより高負荷時に競合する可能性がある。
- 必要なセキュリティ対策が完了するまでは開発・テスト環境に限定する。

## 18. 関連ドキュメント

- [会員・認証API設計書](api-design.md)
- [会員・認証データベース設計書](database-design.md)
- [メール認証コード管理基盤 設計・実装ガイド](email-verification.md)
- [会員登録・メール認証連携設計書](signup-flow.md)
- [メールアドレス認証・会員有効化設計書](email-verification-flow.md)
- [メール送信基盤 設定・利用ガイド](mail-setup.md)

## 19. 関連Issue

- #34 会員登録API
- #37 メール送信基盤
- #39 Redis認証コード管理
- #43 会員登録とメール送信の連携
- #48 メールアドレス認証および会員有効化
- [#52 メール認証コード再発行および再送信APIの実装](https://github.com/sisa-it-1/sisa_final_project/issues/52)

## 20. 変更履歴

| 日付       | 内容                                       | 関連Issue |
| ---------- | ------------------------------------------ | --------- |
| 2026-12-11 | メール認証コード再発行・再送信設計書を作成 | #52       |

## Issue #54による追加実装

再発行APIにIP・メールアドレス単位のRate Limitingを追加した。本制限は既存の60秒間隔制限および1時間最大3回の再発行制限と独立する。Rate Limitingで拒否された場合、既存の認証コード、Cooldownおよび再発行回数を変更しない。

- [認証関連API Rate Limiting設計・実装ガイド](rate-limiting.md)

Issue #62のLocalログインおよび試行制限の現行仕様：[Localログイン設計・実装ガイド](local-login.md)。本書の過去Issueのテスト結果・実装範囲は当時の記録として保持する。
