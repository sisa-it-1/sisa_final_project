# メール認証コード管理基盤 設計・実装ガイド

## 1. 概要

本ドキュメントでは、Tsunagu-Workにおける
メール認証コード管理基盤の設計および実装について説明する。

メールアドレス・パスワードによる会員登録時に必要となる
メールアドレス所有権確認のための内部基盤を提供する。

関連Issue：#39、#43、#48、#52

## 2. 実装範囲

### Issue #39で実装した機能

- 認証コードの生成
- HMAC-SHA256による認証コードの保護
- Redisによる認証情報の保存
- 有効期限の管理
- 認証失敗回数の管理
- 認証コードの検証
- 認証コードの再発行
- 認証コードの一回限りの使用
- 同時リクエストに対する整合性の維持
- 単体テストおよびRedis統合テスト

### Issue #43で実装した機能

- 会員登録APIとの連携
- DBコミット完了後の認証コード発行
- SMTPメール送信処理との連携
- Redis接続障害およびタイムアウト時の処理
- SMTP送信障害時のPENDING会員情報の維持
- メール送信障害時の認証情報保持
- メール送信状態のAPIレスポンスへの反映
- MySQL・Redis・Mailpitによる全体連携統合テスト

### Issue #48で実装した機能

- メールアドレス認証API
- PENDING会員の取得および状態確認
- ローカルパスワードの照合
- Redis認証コード検証との連携
- 認証成功時の会員有効化
- email_verified_atの保存
- 悲観的ロックによる同時実行制御
- Redis障害時の会員状態維持
- DBロールバック時の認証情報消費状態の確認
- MySQL・Redis統合テスト
- Mailpitによる全体連携統合テスト

### Issue #52で実装した機能

- 初回発行と再発行の責務分離
- 再発行・再送信API、間隔制限、Fixed Window回数制限
- 旧コード無効化および失敗回数初期化
- 不正なRedisデータへの防御処理
- 悲観的ロックによる競合制御
- 単体テストおよび統合テスト

### 未実装の機能

- システム全体のメール送信回数制限
- 未認証アカウントの安全な所有権回復および再登録
- 第三者による先行登録への対策
- アカウント列挙および処理時間差への追加対策
- SMTP配送順序の制御および永続的な再試行機構

## 3. 認証コードの仕様

| 項目                   | 内容                               |
| ---------------------- | ---------------------------------- |
| コード形式             | ASCII数字6桁                       |
| データ型               | String                             |
| 生成方式               | SecureRandom                       |
| コード範囲             | 000000〜999999                     |
| 保護方式               | HMAC-SHA256                        |
| HMAC秘密鍵             | Base64形式・デコード後32バイト以上 |
| 保存先                 | Redis                              |
| データ構造             | Hash                               |
| 有効期限               | 300秒                              |
| 最大認証失敗回数       | 5回                                |
| 最大コード生成試行回数 | 5回                                |
| 同時実行制御           | Redis Lua Script                   |
| 再発行間隔             | 60秒                               |
| 再発行制限期間         | 1時間                              |
| 最大再発行回数         | 3回                                |
| 制限方式               | Fixed Window                       |

先頭に0を含む認証コードを扱うため、
認証コードのデータ型にはStringを使用する。

## 4. アーキテクチャ

```mermaid
flowchart TD
    A["AuthController"] --> B["AuthService"]
    B --> T["SignupTransactionService"]
    T --> U["UserRepository / LocalCredentialRepository"]
    U --> DB[("MySQL")]
    T -->|Commit / result| B
    B --> I["InitialEmailVerificationTransactionService"]
    B --> X["EmailVerificationResendTransactionService"]
    B --> Y["EmailVerificationTransactionService"]
    I --> L["UserRepository / SELECT FOR UPDATE"]
    X --> L
    Y --> L
    L --> DB
    I --> V["EmailVerificationService"]
    X --> V
    Y --> V
    V --> G["VerificationCodeGenerator / VerificationCodeHasher"]
    V --> E["EmailVerificationRepository"]
    E --> LUA["Redis Lua Script"]
    LUA --> R[("Redis")]
    B -->|Transaction終了後| M["VerificationMailService"]
    M --> MS["MailService"]
    MS --> SMTP["SMTP / Mailpit"]
```

SignupTransactionServiceでusersとlocal_credentialsを同一トランザクションに保存する。
会員登録のコミット完了後、InitialEmailVerificationTransactionServiceで独立した
トランザクションを開始し、対象会員の悲観的ロックを取得する。
会員IDおよびPENDING状態を確認し、ロック保持中にRedisへ初回認証情報を保存する。
関連Redis Keyが存在する場合は初回発行を拒否し、既存情報を上書きしない。
初回発行トランザクションが正常に終了した後にSMTP送信を行う。
AuthServiceにはPropagation.NEVERを設定し、既存トランザクション内からの呼び出しを禁止する。
MySQLのロールバックによってRedis更新を自動的に取り消すことはできない。

## 5. クラス構成

| クラス                                     | 責務                                                |
| ------------------------------------------ | --------------------------------------------------- |
| EmailVerificationConfig                    | 設定クラスの登録                                    |
| EmailVerificationProperties                | TTL、失敗回数、再発行間隔・期間・回数、秘密鍵の管理 |
| VerificationCodeGenerator                  | 認証コードの生成                                    |
| VerificationCodeHasher                     | 認証コードのHMAC計算                                |
| VerificationResult                         | 認証結果の定義                                      |
| EmailVerificationRepository                | Redisへのアクセス                                   |
| EmailVerificationService                   | 認証コードの初回発行、再発行および検証              |
| VerificationResendResult                   | 再発行結果の定義                                    |
| InitialEmailVerificationTransactionService | 初回発行時の状態確認とロック                        |
| EmailVerificationResendTransactionService  | 再発行時の状態確認、パスワード照合とロック          |

## 6. HMACによる認証コードの保護

### 6.1 採用理由

6桁の認証コードは100万通りしか存在しない。

単純なハッシュ関数のみで保護した場合、
Redisのデータが漏えいすると、
認証コード候補を総当たりで照合される可能性がある。

そのため、本プロジェクトでは秘密鍵を利用する
HMAC-SHA256を採用する。

### 6.2 HMAC計算対象

HMACの計算対象は以下の形式とする。

```text
email-verification:v1:{userId}:{code}
```

例：

```text
email-verification:v1:42:012345
```

ユーザーIDを含めることで、
同じ認証コードであっても、
異なるユーザー間では異なるHMAC値となる。

### 6.3 保存形式

HMAC-SHA256の計算結果は32バイトとなる。

Redisには64桁の16進数文字列に変換して保存する。

認証コードの平文はRedisに保存しない。

## 7. Redisデータ構造

### 7.1 Key

| Key                                             | 型     | TTL    |
| ----------------------------------------------- | ------ | ------ |
| `auth:email-verification:{userId}`              | Hash   | 300秒  |
| `auth:email-verification:cooldown:{userId}`     | String | 60秒   |
| `auth:email-verification:resend-count:{userId}` | String | 3600秒 |

コードの削除や期限切れによって制限Keyは初期化されない。

### 7.2 Hash構造

| Field    | 型                  | 説明                  |
| -------- | ------------------- | --------------------- |
| codeHash | String              | HMAC-SHA256の計算結果 |
| attempts | Integer相当の文字列 | 認証失敗回数          |

保存例：

```text
Key: auth:email-verification:42
Type: HASH

codeHash: <64桁のHMAC文字列>
attempts: 0

TTL: 300 seconds
```

### 7.3 TTL管理

- 発行時に300秒のTTLを設定する。
- 認証失敗時にTTLを延長しない。
- 新しい認証コードの発行時にTTLを再設定する。
- 有効期限が切れた認証情報はRedisによって失効する。

## 8. 認証コードの発行処理

対象メソッド：`String issueCode(long userId)`

```mermaid
flowchart TD
    A["初回発行要求"] --> B["ユーザーID検証・コード生成・HMAC計算"]
    B --> C{"関連する3 Keyのいずれかが存在するか"}
    C -->|はい| D["初回発行拒否"]
    C -->|いいえ| E["HMAC・attempts・TTLを保存"]
    E --> F["Cooldown設定"]
    F --> G["認証コード返却"]
```

初回発行ではコードを1回生成する。既存の認証情報または制限情報が存在する場合は上書きしない。
初回発行時は再発行回数Keyを作成しない。
InitialEmailVerificationTransactionServiceで会員状態確認と悲観的ロックを行う。
コード平文は内部メール送信処理のみで利用する。

## 9. 認証コードの検証処理

対象メソッド：

```java
VerificationResult verifyCode(long userId, String code)
```

### 処理フロー

```mermaid
flowchart TD
    A["認証要求"] --> B["入力値検証"]
    B --> C["HMAC計算"]
    C --> D{"Redis Keyが存在するか"}
    D -- "いいえ" --> E["EXPIRED_OR_NOT_FOUND"]
    D -- "はい" --> F{"失敗回数が上限以上か"}
    F -- "はい" --> G["ATTEMPTS_EXCEEDED"]
    F -- "いいえ" --> H{"HMACが一致するか"}
    H -- "はい" --> I["Redis Key削除"]
    I --> J["SUCCESS"]
    H -- "いいえ" --> K["失敗回数を加算"]
    K --> L{"失敗回数が上限に達したか"}
    L -- "はい" --> G
    L -- "いいえ" --> M["INVALID_CODE"]
```

### 認証結果

| 結果                 | 説明                           |
| -------------------- | ------------------------------ |
| SUCCESS              | 認証成功                       |
| INVALID_CODE         | 認証コード不一致               |
| EXPIRED_OR_NOT_FOUND | 有効期限切れまたは認証情報なし |
| ATTEMPTS_EXCEEDED    | 認証失敗回数の上限到達         |

不正な形式の認証コードは、
Redisにアクセスする前に拒否する。

## 10. 認証失敗回数の管理

最大認証失敗回数は5回とする。

|        失敗回数 | 認証結果          |
| --------------: | ----------------- |
|               1 | INVALID_CODE      |
|               2 | INVALID_CODE      |
|               3 | INVALID_CODE      |
|               4 | INVALID_CODE      |
|               5 | ATTEMPTS_EXCEEDED |
| 6回目以降の要求 | ATTEMPTS_EXCEEDED |

5回目の認証失敗が発生した時点で、
当該認証コードの使用を制限する。

上限到達後は正しいコードであっても認証を拒否する。

認証情報は有効期限まで保持することで、
有効期限切れと認証回数超過を区別できるようにする。

## 11. 認証コードの再発行

対象メソッド：`String resendCode(long userId)`

Cooldownと回数制限を確認し、許可された場合のみ新しいHMACを保存する。
認証失敗回数を0に初期化し、コードTTLとCooldownを再設定する。
最初の再発行成功時に回数Keyと制限期間を設定し、以降はINCRで加算する（TTLは延長しない）。
現在保存されているコードと重複した場合、最大5回まで生成を試行する。
重複による再試行や制限拒否では既存データおよびTTLを変更しない。
過去に失効・削除されたコードを永久に記録する方式ではない。

詳細：[メール認証コード再発行・再送信設計書](email-verification-resend-flow.md)

## 12. Redis Lua Script

### 12.1 発行処理

`backend/src/main/resources/redis/issue-verification-code.lua`

| 戻り値 | 意味                              |
| -----: | --------------------------------- |
|      0 | 関連Keyが存在するため初回発行拒否 |
|      1 | 初回発行成功                      |

HMAC・attempts・TTL・Cooldownの保存を原子的に実行する。

### 12.2 検証処理

ファイル：

```text
backend/src/main/resources/redis/verify-email-code.lua
```

以下の処理を原子的に実行する。

1. 認証情報の存在確認
2. 認証失敗回数の確認
3. HMACの一致確認
4. 認証成功時の認証情報削除
5. 認証失敗時の失敗回数加算
6. 認証結果の返却

| 戻り値 | 意味                 |
| -----: | -------------------- |
|      0 | SUCCESS              |
|      1 | INVALID_CODE         |
|      2 | EXPIRED_OR_NOT_FOUND |
|      3 | ATTEMPTS_EXCEEDED    |

Lua Scriptを使用することで、
複数のリクエストが同時に実行された場合でも、
検証処理の途中に別のRedisコマンドが
割り込むことを防止する。

ただし、Lua Scriptの原子性は、
エラー発生時の自動ロールバックを保証するものではない。

### 12.3 再発行処理

`backend/src/main/resources/redis/resend-verification-code.lua`

| 戻り値 | 意味           |
| -----: | -------------- |
|      0 | SUCCESS        |
|      1 | DUPLICATE_CODE |
|      2 | COOLDOWN       |
|      3 | LIMIT_EXCEEDED |

間隔・回数制限および既存データの型・値・TTLを確認した後に更新する。
Lua Scriptの原子的実行は実行途中のエラーに対するロールバックを意味しない。

## 13. 同時実行制御

### 13.1 正しい認証コードの同時検証

同一の正しい認証コードに対して、
2件の認証要求を同時に実行する。

期待結果：

| 結果                 | 件数 |
| -------------------- | ---: |
| SUCCESS              |    1 |
| EXPIRED_OR_NOT_FOUND |    1 |

### 13.2 誤った認証コードの同時検証

初期失敗回数が0の状態で、
10件の誤った認証要求を同時に実行する。

期待結果：

| 結果              | 件数 |
| ----------------- | ---: |
| INVALID_CODE      |    4 |
| ATTEMPTS_EXCEEDED |    6 |

最終的な認証失敗回数は5となる。

## 14. 環境設定

### 14.1 application.yaml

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

### 14.2 秘密鍵の生成

```bash
openssl rand -base64 32
```

### 14.3 .env

```dotenv
EMAIL_VERIFICATION_HMAC_SECRET=生成した秘密鍵
```

秘密鍵は各自の開発環境で設定する。

実際の秘密鍵をリポジトリにコミットしない。

同一の実行環境で複数のBackendインスタンスを
稼働させる場合は、同一の秘密鍵を使用する。

秘密鍵を変更した場合、
変更前の秘密鍵で発行した認証コードは検証できなくなる。

### 14.4 テスト環境

テスト環境ではテスト専用の固定秘密鍵を使用する。

本番環境および通常の開発環境では使用しない。

## 15. テスト

### 15.1 単体テスト

Issue #39実装時点のテストケース数：

| テストクラス                  | 件数 |
| ----------------------------- | ---: |
| VerificationCodeGeneratorTest |    8 |
| VerificationCodeHasherTest    |   17 |
| EmailVerificationServiceTest  |   13 |
| 合計                          |   38 |

### 15.2 Redis統合テスト

Testcontainersを利用して、
開発環境から独立したRedisコンテナを起動する。

以下の項目を検証する。

1. HMAC保存およびTTL設定
2. 正常認証および使用済みコードの再利用防止
3. 未発行コードの拒否
4. 認証失敗回数の増加およびTTL維持
5. 上限到達前の正常認証
6. 最大認証失敗回数の制限
7. 有効期限切れ
8. 再発行時の旧コード無効化
9. 同一コードの再発行拒否
10. ユーザー間の認証情報分離
11. 同時認証時の重複成功防止
12. 同時失敗要求に対する上限制御

Issue #52ではRepository単体テスト、実際のCooldown・Fixed Window満了、回数制限、
失敗回数リセット、不正なRedisデータ、競合制御の検証を追加した。
最新の件数はGradleレポートを参照する。

### 15.3 テスト実行

```bash
cd backend

./gradlew test \
  --tests "com.sisa.domain.auth.verification.*" \
  --tests "com.sisa.domain.auth.service.EmailVerificationServiceTest" \
  --tests "com.sisa.domain.auth.service.EmailVerificationServiceIntegrationTest"
```

### 15.4 全体ビルド

```bash
./gradlew spotlessCheck
./gradlew clean build
```

## 16. セキュリティ方針

- SecureRandomを利用する。
- 認証コードを平文でRedisに保存しない。
- 認証コードや秘密鍵をログに出力しない。
- 認証コードをAPIレスポンスに含めない。
- 秘密鍵をGit管理対象に含めない。
- 有効期限を設定する。
- 認証失敗回数を制限する。
- 認証成功時に認証情報を削除する。
- ユーザーID単位で認証情報を分離する。
- Lua Scriptを利用して同時実行時の整合性を維持する。

## 17. 制約事項および後続課題

Issue #43によって会員登録APIから
認証コード発行および認証メール送信を実行できる。

Issue #48によってメールアドレス認証APIおよび
会員有効化機能を追加した。

### 17.1 メールアドレス認証

POST /api/auth/verify-emailでは、
会員状態およびパスワードを確認した後に、
Redisの認証コードを検証する。

認証成功時には認証情報を削除し、
MySQLの会員ステータスをACTIVEへ変更する。

同一会員への並行認証リクエストは、
MySQLの悲観的ロックによって制御する。

MySQLとRedisの処理は独立しているため、
MySQLトランザクションがロールバックされた場合でも、
削除済みのRedis認証情報は復元されない。

Issue #52で認証コード再発行・再送信APIを実装した。
会員がPENDING状態で、登録時のパスワードおよび再発行制限の条件を満たす場合は、
新しい認証コードを取得できる。消費済みコードの自動復元は行わない。
第三者による先行登録に対する安全な所有権回復は後続課題とする。

詳細は以下の設計書を参照する。

- [メールアドレス認証・会員有効化設計書](email-verification-flow.md)

### 17.2 再発行および再送信

Issue #52で再発行API、60秒間隔制限および1時間に最大3回のFixed Window制限を実装した。
Issue #54で対象APIのIP・メールアドレス単位の制限を実装した。ログインAPIの試行制限は#62で実装済みである。システム全体のメール送信量制限は後続課題である。
SMTP配送順序は保証しない。

- [メール認証コード再発行・再送信設計書](email-verification-resend-flow.md)

### 17.3 外部システム障害

会員登録のDBコミット後、初回認証コード発行時にRedisConnectionFailureExceptionまたはQueryTimeoutExceptionが発生した場合はNOT_SENTを返却する。
Rate Limiting確認時の通信障害（#54）は業務処理前に503 / AUTH_RATE_LIMIT_UNAVAILABLEを返す。

SMTP送信障害の場合、
会員登録APIはNOT_CONFIRMEDを返却する。

両方の場合において、
コミット済みのPENDING会員情報は維持する。

認証コード発行後のSMTP障害では、
Redisの認証情報を削除しない。

永続的な自動再試行および安全な所有権回復は未実装である。
再発行時のRedis接続障害・タイムアウトはHTTP 503、SMTP障害はHTTP 200 / NOT_CONFIRMEDとなる。

### 17.4 セキュリティ上の後続課題

- 未認証会員の安全な再登録
- 第三者による先行登録への対策
- アカウント列挙への対策
- メール送信の濫用防止
- 認証コードの総当たり攻撃への対策

上記の機能が完成するまでは、
開発・テスト環境での利用を前提とする。

## 18. 関連ドキュメント

- [会員・認証データベース設計書](database-design.md)
- [会員・認証API設計書](api-design.md)
- [メール送信基盤 設定・利用ガイド](mail-setup.md)
- [会員登録・メール認証連携設計書](signup-flow.md)
- [メール認証コード再発行・再送信設計書](email-verification-resend-flow.md)

## 19. 関連Issue

- #26 会員・認証関連のデータベース設計および実装
- #34 メールアドレス・パスワードによる会員登録APIの実装
- #37 Spring MailおよびSMTPによるメール送信基盤の構築
- #39 Redisを利用したメール認証コード管理機能の実装
- #43 会員登録APIとメール認証コード発行・送信処理の連携
- #48 メールアドレス認証APIおよび会員有効化機能の実装
- [#52 メール認証コード再発行および再送信APIの実装](https://github.com/sisa-it-1/sisa_final_project/issues/52)

## Issue #54による追加実装

IP・メールアドレス単位のRate Limitingを追加した。既存の認証コードTTL、認証失敗回数、再発行間隔・回数とは独立して管理する。メール認証用とRate Limiting用のHMAC秘密鍵を分離する。

- [認証関連API Rate Limiting設計・実装ガイド](rate-limiting.md)

Issue #62のLocalログインおよび試行制限の現行仕様：[Localログイン設計・実装ガイド](local-login.md)。本書の過去Issueのテスト結果・実装範囲は当時の記録として保持する。
