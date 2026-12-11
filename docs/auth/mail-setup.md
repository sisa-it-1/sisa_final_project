# メール送信基盤 設定・利用ガイド

- プロジェクト：Tsunagu-Work
- 関連Issue：#37、#43、#48、#52
- 関連設計：[会員・認証API設計書](api-design.md) / [会員・認証データベース設計書](database-design.md)

## 1. 目的と対象範囲

Spring MailおよびSMTPを利用した
共通メール送信基盤を提供する。

開発環境ではMailpitを利用し、
外部の利用者に実際のメールを送信せずに、
宛先・件名・本文・文字コードを確認できるようにする。

Issue #37ではSMTP設定、共通メール送信処理、
メール認証コード通知用の日本語メール、
単体テストおよびSMTP統合テストを実装した。

Issue #39ではRedisによる認証コード管理基盤を実装した。

Issue #43では会員登録APIから認証コード発行処理および
認証メール送信処理を呼び出す機能を実装した。

メールアドレス認証および会員有効化はIssue #48、認証コード再発行・再送信はIssue #52で実装済みである。
安全な所有権回復および追加の不正登録対策は後続課題とする。

## 2. 構成

```mermaid
flowchart TD
    V[VerificationMailService] --> M[MailService]
    P[MailProperties] --> M
    M --> J[JavaMailSender]
    J -->|SMTP| S[Mailpit / 外部SMTPサーバー]
    S -->|開発環境| W[Mailpit Web UI]
```

| コンポーネント             | 役割                                   |
| -------------------------- | -------------------------------------- |
| `spring-boot-starter-mail` | Spring Mailの依存関係                  |
| `MailProperties`           | `app.mail.from` の設定管理と入力値検証 |
| `MailConfig`               | ConfigurationPropertiesのBean登録      |
| `MailErrorCode`            | メール送信失敗時の共通エラー定義       |
| `MailService`              | MIMEメッセージの構成とSMTP送信         |
| `VerificationMailService`  | 認証コード通知メールの内容構成         |
| Mailpit                    | 開発用SMTPサーバーおよびメール閲覧UI   |

## 3. 開発環境のセットアップ

### 3.1 前提条件

- Docker DesktopまたはDocker EngineとDocker Compose
- ローカルでJavaを実行する場合はJDK 25
- プロジェクトの既存 `.env` 設定（MySQL・Redis）

### 3.2 環境変数

初回は `.env.example` を `.env` にコピーする。既存環境では、DBやRedisのパスワードを維持したまま不足する項目だけを追加する。

```dotenv
# Mailpit
MAILPIT_SMTP_PORT=21025
MAILPIT_WEB_PORT=28025

# SMTP
SMTP_HOST=mailpit
SMTP_PORT=1025
SMTP_USERNAME=
SMTP_PASSWORD=
SMTP_AUTH=false
SMTP_STARTTLS=false
SMTP_STARTTLS_REQUIRED=false
SMTP_SSL=false

# Mail
MAIL_FROM=no-reply@example.com
```

| 環境変数                 | 開発用初期値           | 説明                          |
| ------------------------ | ---------------------- | ----------------------------- |
| `MAILPIT_SMTP_PORT`      | `21025`                | ホスト側SMTPポート            |
| `MAILPIT_WEB_PORT`       | `28025`                | ホスト側Web UIポート          |
| `SMTP_HOST`              | `mailpit`              | SMTP接続先（Compose内）       |
| `SMTP_PORT`              | `1025`                 | SMTP接続先ポート（Compose内） |
| `SMTP_USERNAME`          | 空                     | SMTP認証ユーザー              |
| `SMTP_PASSWORD`          | 空                     | SMTP認証パスワード            |
| `SMTP_AUTH`              | `false`                | SMTP認証の有効化              |
| `SMTP_STARTTLS`          | `false`                | STARTTLSの有効化              |
| `SMTP_STARTTLS_REQUIRED` | `false`                | STARTTLSの必須化              |
| `SMTP_SSL`               | `false`                | 暗黙的TLSの有効化             |
| `MAIL_FROM`              | `no-reply@example.com` | メール送信元アドレス          |

`.env` はGit管理対象外とする。`.env.example` には実際のパスワードを記載しない。

### 3.3 起動

プロジェクトルートで実行する。

```bash
docker compose config --quiet
docker compose up -d --build
docker compose ps
curl -i http://localhost:28080/api/health
```

Mailpitのみ起動する場合：

```bash
docker compose up -d mailpit
```

| 接続元・用途                       | 接続先                 |
| ---------------------------------- | ---------------------- |
| BackendコンテナからのSMTP接続      | `mailpit:1025`         |
| IntelliJ等のホスト側からのSMTP接続 | `127.0.0.1:21025`      |
| Mailpit Web UI                     | http://localhost:28025 |

Mailpitのホスト側ポートは127.0.0.1に限定する。Web UIをインターネットに公開しない。開発用メールに永続化用の名前付きボリュームは追加していないため、データの長期保持は前提としない。

### 3.4 IntelliJ IDEAからの起動

ホストOSでSpring Bootを起動する場合、既存のDataSourceおよびRedis設定を維持し、必要に応じて実行構成の環境変数で `SMTP_HOST=127.0.0.1`、`SMTP_PORT=21025` を指定する。
Compose用の `mailpit:1025` をホスト側でそのまま使用しない。

## 4. SMTP設定方針

`backend/src/main/resources/application.yaml` の `spring.mail` でSMTPを設定し、`app.mail.from` で送信元を管理する。

- 文字コード：UTF-8
- SMTP接続・読み取り・書き込みタイムアウト：各5000ms
- SMTPデバッグログ：無効
- 起動時のSMTP接続テスト：無効
- TLS接続時のサーバー名検証：有効
- 全体Health CheckにおけるMail Health Indicator：無効

SMTPの一時的な障害が全体の起動やHealth Checkを妨げない構成とする。メール送信可否は別途テスト・監視する。各タイムアウトは処理全体の上限を意味しない。

## 5. 実装仕様

### 5.1 共通メール送信

`MailService.sendTextMail(String to, String subject, String body)` を使用する。

- `JavaMailSender` によりMIMEメッセージを生成する。
- `MimeMessageHelper` でUTF-8、送信元、宛先、件名、本文を設定する。
- メールアドレスの構文を検証する。メールアドレスの存在や所有権は確認しない。
- 現時点では添付ファイル・HTML・Multipartを使用しない。
- SMTPサーバーが受理しても、外部の最終宛先への配信完了を保証するものではない。

### 5.2 認証コード通知

`VerificationMailService.sendVerificationCode(String email, String code)` を使用する。

認証コードはASCII数字6桁の文字列として扱う。先頭の0を保持する。不正な形式は `IllegalArgumentException` で拒否する。

件名：`【Tsunagu-Work】メールアドレス認証コード`

本文の例（テストデータ）：

```text
Tsunagu-Workをご利用いただき、ありがとうございます。

メールアドレスの認証を完了するため、
以下の認証コードを入力してください。

認証コード：012345

有効期限：発行から5分間

認証コードは第三者に共有しないでください。

このメールにお心当たりがない場合は、
本メールを破棄してください。

※ 本メールは自動送信されています。
本メールへの返信はできません。

Tsunagu-Work
```

認証コードの有効期限はIssue #39で実装した
RedisのTTLによって管理する。

デフォルトの有効期限は発行時から5分間とする。

認証失敗回数の上限および認証成功時の
一回限りの使用についてもRedisで管理する。

メール本文に記載される有効期限とRedisのTTLは
整合性を維持する必要がある。

メール本文の有効期限は現在5分間の固定表記であるため、
TTL設定を変更する場合はメール本文も変更すること。

### 5.3 例外処理

| 項目           | 値                          |
| -------------- | --------------------------- |
| エラーコード   | `MAIL_SEND_FAILED`          |
| HTTPステータス | 503 Service Unavailable     |
| メッセージ     | `Failed to send the email.` |

`MessagingException` または `MailException` を `BusinessException` に変換する。SMTPの生のエラー内容はクライアントに返却しない。
送信失敗時は例外クラス名のみを警告ログに記録し、本文・認証コード・宛先・SMTP認証情報や元の例外の内容をログ出力しない方針とする。
本Issueではメール送信用の公開HTTP APIを追加しない。

会員登録APIにおいてDBコミット後に
MAIL_SEND_FAILEDが発生した場合は、
AuthServiceでNOT_CONFIRMEDに変換する。

会員情報の作成自体は完了しているため、
HTTP 201 Createdを返却する。

発行済みのRedis認証情報は削除せず、
有効期限まで維持する。

メール送信専用の公開HTTP APIは追加していない。
認証コード再発行APIのSMTP障害時はHTTP 200 / NOT_CONFIRMEDとなり、コードおよび再発行制限を維持する。

## 6. 動作確認

### 6.1 SMTP単体の疎通確認

```bash
curl --url smtp://localhost:21025 \
  --mail-from 'no-reply@example.com' \
  --mail-rcpt 'test@example.com' \
  --upload-file - <<'MAIL'
From: no-reply@example.com
To: test@example.com
Subject: Tsunagu-Work SMTP Test

Mailpit SMTP connection test.
MAIL
```

http://localhost:28025 で受信を確認する。これはSMTPサーバー自体の確認であり、Javaサービスの動作確認ではない。

### 6.2 Backendの環境変数確認

```bash
docker compose exec backend printenv SMTP_HOST SMTP_PORT SMTP_AUTH SMTP_STARTTLS SMTP_STARTTLS_REQUIRED SMTP_SSL MAIL_FROM
```

既定値の場合、`mailpit`、`1025`、4つの `false`、`no-reply@example.com` が表示される。
パスワード等の機密情報を出力しない。

## 7. テスト

| テストクラス                | 種別                       | 追加件数 |
| --------------------------- | -------------------------- | -------: |
| MailServiceTest             | 単体                       |        5 |
| VerificationMailServiceTest | 単体（パラメータ化を含む） |       10 |
| MailServiceIntegrationTest  | SMTP統合                   |        1 |
| 合計                        |                            |       16 |

単体テストではMockを使用し、MIMEの構成、UTF-8、認証コード形式および例外変換を検証する。
SMTP統合テストではTestcontainersで独立したMailpitを起動し、動的に割り当てられたポートを使用して実際にメールを送受信する。Mailpit REST APIにより宛先・送信元・件名・本文を検証する。SMTPクライアントはテスト内で構成されるため、Spring Bootの自動設定やCompose内の通信とは別の検証となる。

```bash
cd backend
./gradlew test --tests 'com.sisa.global.mail.service.MailServiceTest' \
  --tests 'com.sisa.domain.auth.service.VerificationMailServiceTest'
./gradlew test --tests 'com.sisa.global.mail.service.MailServiceIntegrationTest'
./gradlew spotlessCheck
./gradlew clean build
```

SMTP統合テストおよび全体ビルドにはDockerが必要である。開発用ComposeのMailpitを事前に起動する必要はない。
既存の `test` プロファイルではSMTP接続先を `127.0.0.1:1` に設定し、外部SMTPへの意図しない送信を避ける。通常のSMTP統合テストは独自のコンテナの接続情報を使用する。

## 8. トラブルシューティング

| 症状                             | 確認事項                                                |
| -------------------------------- | ------------------------------------------------------- |
| Web UIに接続できない             | `docker compose ps mailpit`、ポート、起動ログ           |
| SMTPに接続できない               | ホスト起動とコンテナ起動の接続先の違い                  |
| 設定変更が反映されない           | `docker compose up -d --build` で再作成                 |
| SMTP認証エラー                   | SMTP認証方式、接続先、資格情報、TLS設定                 |
| メールが受信されない             | 送信処理を実行したか、正しいMailpitを確認しているか     |
| HealthがUPだがメール送信できない | Mail Health Indicatorは無効のため別途SMTP疎通を確認する |

```bash
docker compose logs --tail=50 mailpit
docker compose logs --tail=100 backend
```

## 9. 将来の外部SMTP連携

外部SMTPサービスの提供者は未確定である。運用時は開発用Mailpitを公開・使用しない構成とし、承認された送信元、TLS、資格情報管理、送信上限、配信状況の監視を整備する。

STARTTLS方式（587番ポート）の例では `SMTP_AUTH=true`、`SMTP_STARTTLS=true`、`SMTP_STARTTLS_REQUIRED=true`、`SMTP_SSL=false` を設定する。暗黙的TLS方式の場合は提供者の指定に従う。資格情報は環境変数または適切なシークレット管理機構から与える。

## 10. 会員登録APIとの連携

Issue #43では、会員登録完了後に
認証メールを自動送信する機能を実装した。

### 10.1 処理順序

1. MySQLに会員情報および認証情報を保存する。
2. 会員登録トランザクションをコミットする。
3. 初回発行用のトランザクションを開始し、対象会員の悲観的ロックを取得する。
4. 会員IDおよびPENDING状態を確認し、RedisにHMAC、TTL、Cooldownを保存する。
5. 初回発行トランザクションを終了する。
6. SMTPによる認証メール送信を実行する。
7. メール送信状態をAPIレスポンスに含める。

### 10.2 開発環境での確認

```bash
docker compose up -d --build
```

CSRFトークンを取得した後、
POST `/api/auth/signup`を実行する。

レスポンスのverificationDeliveryStatusが
SENTとなったことを確認する。

Mailpit Web UI：

http://localhost:28025

以下の内容を確認する。

- 登録されたメールアドレスへの送信
- メール送信元
- 日本語の件名および本文
- 6桁の認証コード
- 有効期限の記載

### 10.3 統合テスト

SignupIntegrationTestでは、
Spring Boot Application Context内で
MySQL、RedisおよびMailpitを連携する。

実際のSMTP送信とMailpit HTTP APIを利用して、
認証メールの内容を検証する。

受信した認証コードからHMACを計算し、
Redisに保存された認証情報との一致を確認する。

```bash
cd backend

./gradlew test \
  --tests "com.sisa.domain.auth.service.SignupIntegrationTest"
```

SMTP障害についてはJavaMailSenderのSpyを利用し、
MailSendExceptionを発生させて検証する。

## 11. 後続課題

- 認証関連APIの総合的なRate Limiting（IP単位、パスワード試行制限を含む）
- システム全体のメール送信回数制限
- 未認証アカウントの安全な所有権回復および再登録
- 第三者による先行登録への対策
- アカウント列挙および処理時間差への追加対策
- SMTP配送順序の制御および永続的な再試行機構
- 本番環境のSMTP提供者の決定
- 本番環境の送信上限および配信状況の監視

必要な対策が完了するまでは開発・テスト環境での利用を前提とする。

## 12. 関連ドキュメント

- [会員・認証API設計書](api-design.md)
- [メール認証コード管理基盤 設計・実装ガイド](email-verification.md)
- [会員登録・メール認証連携設計書](signup-flow.md)
- [メール認証コード再発行・再送信設計書](email-verification-resend-flow.md)

## 13. 認証コード再発行・再送信APIとの連携

Issue #52では既存のVerificationMailServiceおよびMailServiceを再利用する。
Redis再発行の成功とMySQLトランザクション終了後にSMTP送信する。

### 13.1 開発環境での確認

1. Docker Composeを起動し、CSRFトークンを取得する。
2. POST /api/auth/signupで新規登録し、Mailpitで初回コードを確認する。
3. 初回発行直後の再発行が429で拒否されることを確認する。
4. 初回発行から60秒経過後、POST /api/auth/resend-verification-codeを実行する。

```json
{
    "email": "user@example.com",
    "password": "TestPassword123!"
}
```

5. HTTP 200 / SENTおよびMailpitの新しいメールを確認する。
6. 旧コードが拒否され、新コードでACTIVEになることを確認する。

### 13.2 SMTP障害時の処理

再発行成功後のSMTP障害ではHTTP 200 / NOT_CONFIRMEDを返却する。
コード、Cooldown、再発行回数を維持し、自動再発行しない。
SMTPの配送順序は保証せず、現在のRedis情報に対応するコードのみ有効とする。

### 13.3 統合テスト

```bash
cd backend
./gradlew test --tests "com.sisa.domain.auth.service.SignupIntegrationTest"
```

MySQL・Redis・Mailpitで全体連携を検証し、SMTP障害はJavaMailSenderへの例外注入で再現する。
