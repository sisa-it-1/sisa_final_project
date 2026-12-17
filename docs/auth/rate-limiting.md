# 認証関連API Rate Limiting設計・実装ガイド

## 1. 基本情報

| 項目         | 内容             |
| ------------ | ---------------- |
| プロジェクト | Tsunagu-Work     |
| 対象ドメイン | Auth             |
| 関連Issue    | #54              |
| 実装日       | 2026-12-12       |
| 制限方式     | Fixed Window     |
| データ管理   | Redis            |
| 同時実行制御 | Redis Lua Script |
| 識別子の保護 | HMAC-SHA256      |
| 障害時の方針 | Fail Closed      |

## 2. 概要・目的

認証関連APIに対する過剰なリクエスト、
認証情報の総当たり試行および認証メールの大量送信を
抑制するため、Rate Limitingを実装する。

IPアドレス単位およびメールアドレス単位で
リクエスト回数を管理する。

また、リクエスト制限の確認に失敗した場合は
認証処理を実行しないFail Closed方式を採用する。

本機能は既存のメール認証コード管理、
認証失敗回数制限および再発行制限と独立して動作する。

## 3. 実装範囲

### 3.1 対象

- IPアドレス単位のRate Limiting
- メールアドレス単位のRate Limiting
- API単位の制限設定
- Redis Lua Scriptによる原子的な回数管理
- HMAC-SHA256による識別子の保護
- 信頼できるReverse ProxyからのIP情報取得
- Spring Security Filter Chainとの統合
- Bean Validation後のメールアドレス単位の制限
- HTTP 429およびRetry-Afterヘッダー
- Redis接続障害およびタイムアウト時の処理
- 単体テスト、Redis統合テストおよびAPI統合テスト

### 3.2 対象外

- ログインAPI固有のパスワード試行制限（Issue #54の対象外、#62で実装済み）
- JWT Access Token
- Redis Refresh Token内部管理基盤（#60・#67）。公開更新APIのIP制限は#85で実装済み。
- Google認証API固有のIP制限（#54の対象外、#100で実装済み）
- CAPTCHA
- WAFおよびDDoS対策
- システム全体のメール送信数制限
- 未認証アカウントの安全な所有権回復
- 永続的なアカウントロック

## 4. Rate Limitingポリシー

### 4.1 対象API

| HTTP Method | Endpoint                           | IP単位     | メール単位  |
| ----------- | ---------------------------------- | ---------- | ----------- |
| POST        | /api/auth/signup                   | 10回 / 1分 | 5回 / 10分  |
| POST        | /api/auth/verify-email             | 30回 / 1分 | 10回 / 10分 |
| POST        | /api/auth/resend-verification-code | 20回 / 1分 | 5回 / 10分  |
| POST | /api/auth/login | 30回 / 1分 | 5回 / 5分 |
| POST | /api/auth/refresh | 60回 / 1分 | 対象外 |
| POST | /api/auth/google/challenge | 30回 / 1分 | 対象外 |
| POST | /api/auth/google/login | 30回 / 1分 | 対象外 |
| POST | /api/auth/logout | 60回 / 1分 | 対象外 |
| POST / DELETE | /api/auth/tenant-context（共有） | 30回 / 1分 | 対象外 |

上記はapplication.yamlのデフォルト設定である。

設定値はAuthRateLimitPropertiesによって管理する。

APIごとに独立した制限を適用するため、
会員登録APIの制限超過によって
メール認証APIが直接制限されることはない。

### 4.2 対象外API

以下のAPIには本IssueのRate Limitingを適用しない。

- GET /api/auth/csrf
- GET /actuator/health
- GET /api/health（Nginx経由）
- その他の認証関連API
- 対象APIに対するPOST以外のHTTP Method（`/api/auth/tenant-context` のDELETEを除く）

対象外APIへのアクセス可否は
既存のSpring Security設定に従う。

## 5. システム構成

```mermaid
flowchart TD
    C["Client"] --> N["Nginx"]
    N --> F["AuthRateLimitFilter"]
    F --> I["ClientIpResolver"]
    I --> R1["IP Rate Limiting"]
    R1 --> CS["CSRF検証"]
    CS --> V["Bean Validation"]
    V --> AC["AuthController"]
    AC --> R2["Email Rate Limiting"]
    R2 --> AS["AuthService"]
    AS --> DB["MySQL"]
    AS --> EV["メール認証コード管理"]
    AS --> M["SMTP / Mailpit"]

    R1 --> RS["AuthRateLimitService"]
    R2 --> RS
    RS --> RP["AuthRateLimitRepository"]
    RP --> L["Redis Lua Script"]
    L --> REDIS["Redis"]
    EV --> REDIS
```

IP単位とメールアドレス単位の制限は
共通のAuthRateLimitServiceおよび
AuthRateLimitRepositoryを利用する。

## 6. リクエスト処理順序

1. NginxでIP関連ヘッダーを設定する。
2. ClientIpResolverでクライアントIPを解決する。
3. AuthRateLimitFilterでIP単位の制限を確認する。
4. Spring SecurityでCSRF検証を行う。
5. Spring MVCでJSON解析およびBean Validationを行う。
6. AuthControllerでメールアドレス単位の制限を確認する。
7. AuthServiceで認証関連の業務処理を行う。
8. 必要に応じてMySQL、RedisおよびSMTPを利用する。

### 6.1 IP単位の制限

IP単位の制限はCSRF検証より前に実行する。

CSRFトークンが存在しないリクエストや、
入力値が不正なリクエストについても
IP単位のリクエスト回数に含める。

### 6.2 メールアドレス単位の制限

メールアドレス単位の制限は
Bean Validation成功後に実行する。

会員の存在確認、パスワード照合、
認証コード検証およびDB更新より先に実行する。

以下の場合もリクエスト回数に含める。

- 存在しないメールアドレス
- 登録済みメールアドレス
- パスワード不一致
- 認証コード不一致
- 再発行間隔制限
- 再発行回数制限

### 6.3 制限回数の取り扱い

IP単位の制限を超過した場合、
メールアドレス単位の制限確認は実行しない。

メールアドレス単位の制限を超過した場合でも、
既に消費したIP単位の回数は復元しない。

認証処理の成功・失敗にかかわらず、
許可済みのリクエスト回数は復元しない。

## 7. Fixed Window方式

最初のリクエストを受信した時点から
一定期間のリクエスト回数を管理する。

例：最大3回、制限期間60秒の場合

| 経過時間 | リクエスト     | Counter | 結果 |
| -------- | -------------- | ------- | ---- |
| 0秒      | 1回目          | 1       | 許可 |
| 10秒     | 2回目          | 2       | 許可 |
| 20秒     | 3回目          | 3       | 許可 |
| 30秒     | 4回目          | 3       | 拒否 |
| 45秒     | 5回目          | 3       | 拒否 |
| 60秒以降 | 次のリクエスト | 1       | 許可 |

後続リクエストによってTTLを延長しない。

制限超過時にはCounterおよびTTLを変更しない。

制限期間満了後はRedis Keyが削除され、
次のリクエストによって新しい制限期間を開始する。

Fixed Window方式では制限期間の境界付近に
リクエストが集中する可能性がある。

より厳密な流量制御が必要な場合は、
Sliding WindowやToken Bucket等の方式を検討する。

## 8. Redisデータ設計

### 8.1 Redis Key

IP単位：

```text
auth:rate-limit:ip:{endpoint}:{identifierHash}
```

メールアドレス単位：

```text
auth:rate-limit:email:{endpoint}:{identifierHash}
```

### 8.2 Endpoint識別子

| API              | 識別子                   |
| ---------------- | ------------------------ |
| 会員登録         | signup                   |
| メール認証       | verify-email             |
| 認証コード再発行 | resend-verification-code |
| Localログイン | login |
| Google Challenge発行 | google-challenge |
| Googleログイン | google-login |
| Refresh Token更新 | refresh |
| ログアウト | logout |
| 会社選択・切替・解除 | tenant-context |

### 8.3 Redisデータ

| 項目        | 内容                         |
| ----------- | ---------------------------- |
| データ型    | String                       |
| Value       | 正の整数形式のリクエスト回数 |
| TTL         | APIおよびScopeごとの制限期間 |
| 初期値      | 1                            |
| 永続的なKey | 許可しない                   |

IPアドレス、メールアドレスおよび
認証情報の平文をRedis Keyに含めない。

### 8.4 既存Redisデータとの分離

メール認証コード管理用のRedis Keyとは
独立した名前空間を使用する。

本機能の制限超過によって、
既存の認証コード、認証失敗回数、
Cooldownおよび再発行回数を変更しない。

## 9. HMACによる識別子の保護

識別子の保護にはHMAC-SHA256を使用する。

HMACの入力形式：

```text
auth-rate-limit:v1:{endpoint}:{scope}:{normalizedIdentifier}
```

生成結果は64文字の小文字16進数文字列とする。

APIおよびScopeをHMACの入力に含めることで、
同一の識別子でも用途ごとに異なる値を生成する。

### 9.1 メールアドレスの正規化

User.normalizeEmail()を使用する。

メールアドレスの前後の空白および
大文字・小文字の違いによる制限回避を防止する。

### 9.2 IPアドレスの正規化

ClientIpResolverによってIPアドレスを正規化する。

IPv4およびIPv6のリテラル形式に対応する。

IPv4-mapped IPv6については
対応するIPv4アドレスとして扱う。

DNSによるホスト名解決は行わない。

### 9.3 秘密鍵管理

Rate Limiting専用のHMAC秘密鍵を使用する。

メール認証コード保護用の秘密鍵とは分離する。

秘密鍵の要件：

- Base64形式
- デコード後32バイト以上
- Git管理対象外
- APIレスポンスおよびログに出力しない

秘密鍵を変更すると既存のCounterとは
異なるRedis Keyが生成される。

そのため、鍵変更前の制限状態は引き継がれない。
旧Keyは設定済みのTTLによって削除される。

## 10. Redis Lua Script

ファイル：

backend/src/main/resources/redis/auth-rate-limit.lua

### 10.1 入力

| 項目    | 内容               |
| ------- | ------------------ |
| KEYS[1] | Rate Limiting Key  |
| ARGV[1] | 最大リクエスト回数 |
| ARGV[2] | 制限期間（ミリ秒） |

### 10.2 戻り値

| 戻り値      | 内容                                 |
| ----------- | ------------------------------------ |
| 0           | リクエスト許可                       |
| 正の整数    | 拒否、再試行までの残り時間（ミリ秒） |
| Redis Error | 不正な引数またはデータ状態           |

### 10.3 処理内容

1. Key数、引数数および設定値を検証する。
2. Redis Keyが存在しなければCounterを1として作成する。
3. 初回作成時にTTLを設定する。
4. 既存Keyのデータ型、CounterおよびTTLを検証する。
5. 最大回数に達している場合は残り時間を返す。
6. 最大回数未満の場合はINCRを実行する。
7. 既存のTTLを維持する。

全処理を単一のLua Script内で実行することで、
複数リクエストが同時に到達した場合も
同一Keyに対する原子的な回数管理を行う。

IP単位とメールアドレス単位の処理全体を
単一のトランザクションにするものではない。

### 10.4 不正データへの対応

以下の状態を検出した場合は処理を中断する。

- 不正な最大リクエスト回数
- 不正な制限期間
- 不正なRedisデータ型
- 不正なCounter形式または範囲
- TTLが存在しないKey
- 不正なLua Script戻り値

不正な状態を正常なリクエスト許可に変換しない。

## 11. Reverse ProxyおよびクライアントIP

### 11.1 基本方針

通常はHttpServletRequest.getRemoteAddr()を利用する。

直接の接続元が信頼できるProxyである場合のみ、
X-Real-IPヘッダーを利用する。

任意のクライアントが送信した転送ヘッダーを
無条件で信頼しない。

### 11.2 Nginx設定

```nginx
proxy_set_header X-Real-IP $remote_addr;
proxy_set_header X-Forwarded-For $remote_addr;
proxy_set_header X-Forwarded-Proto $scheme;
proxy_set_header Forwarded "";
```

外部クライアントから受信したIP関連ヘッダーを
そのままBackendに転送しない。

### 11.3 Dockerネットワーク

| 項目                  | 設定値           |
| --------------------- | ---------------- |
| Proxy Network         | 172.30.54.0/24   |
| 動的IP割当範囲        | 172.30.54.128/25 |
| Nginx固定IP           | 172.30.54.10     |
| 信頼Proxyのデフォルト | 172.30.54.10     |

信頼Proxyは個別のIPアドレスで指定する。

同一サブネット内のすべてのコンテナを
信頼する構成にはしない。

### 11.4 不正なヘッダー

以下の場合はX-Real-IPを使用せず、
直接の接続元IPを利用する。

- 信頼できないProxyからのリクエスト
- X-Real-IPが存在しない場合
- 複数のX-Real-IPヘッダー
- 不正なIPアドレス形式

X-Forwarded-ForおよびForwardedヘッダーから
クライアントIPを直接解決しない。

Spring BootのForwarded Header自動処理は
無効化する。

```yaml
server:
    forward-headers-strategy: none
```

### 11.5 本番環境への適用

Docker Desktopのネットワーク構成によっては、
複数クライアントが同一Gateway IPとして
認識される可能性がある。

AWS ALB、CloudFront等を導入する場合は、
実際のProxy構成に合わせて信頼境界および
クライアントIP解決方式を再設計する。

## 12. Spring Securityとの統合

AuthRateLimitFilterはCsrfFilterより前に登録する。

```java
.addFilterBefore(
    authRateLimitFilter,
    CsrfFilter.class)
```

FilterRegistrationBeanを利用して
Servlet Filterとしての自動登録を無効化する。

```java
registration.setEnabled(false);
```

これにより、同一Filterが
Security Filter ChainとServlet Filter Chainの
両方で登録されることを防止する。

既存のCSRF対策および認証・認可設定は維持する。

## 13. エラーレスポンス

### 13.1 エラーコード

| HTTP | Error Code                   | 内容                                             |
| ---- | ---------------------------- | ------------------------------------------------ |
| 429  | AUTH_RATE_LIMIT_EXCEEDED     | IPまたはメール単位の制限超過                     |
| 503  | AUTH_RATE_LIMIT_UNAVAILABLE  | Rate Limiting基盤の通信障害                      |
| 500  | COMMON_INTERNAL_SERVER_ERROR | 不正なRedisデータ、Luaエラー、その他の内部エラー |

### 13.2 HTTP 429

Content-Type: application/problem+json

Retry-After: 45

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

Retry-Afterには再試行までの秒数を設定する。

ミリ秒単位の残り時間は秒単位に切り上げる。

例：

| 残り時間 | Retry-After |
| -------- | ----------- |
| 1ms      | 1秒         |
| 1000ms   | 1秒         |
| 1001ms   | 2秒         |
| 45001ms  | 46秒        |

IP単位とメールアドレス単位で
共通のエラーコードを返却する。

内部のCounter、識別子、HMACおよび
秘密鍵はレスポンスに含めない。

### 13.3 HTTP 503

```json
{
    "type": "about:blank",
    "title": "Service Unavailable",
    "status": 503,
    "detail": "Authentication is temporarily unavailable.",
    "instance": "/api/auth/signup",
    "code": "AUTH_RATE_LIMIT_UNAVAILABLE"
}
```

Redis接続障害等によって制限確認ができない場合は
認証処理を実行しない。

Retry-Afterは設定しない。

### 13.4 既存HTTP 429との区別

| Error Code                              | Retry-After |
| --------------------------------------- | ----------- |
| AUTH_RATE_LIMIT_EXCEEDED                | あり        |
| AUTH_VERIFICATION_ATTEMPTS_EXCEEDED     | なし        |
| AUTH_VERIFICATION_RESEND_COOLDOWN       | なし        |
| AUTH_VERIFICATION_RESEND_LIMIT_EXCEEDED | なし        |

フロントエンドではHTTPステータスだけではなく、
Error Codeによってエラーの種類を判定する。

## 14. Redis障害時の処理

### 14.1 Fail Closed

Redisから制限確認結果を取得できない場合、
リクエストを許可しない。

Rate Limiting段階で拒否された場合は
AuthServiceを実行せず、
会員情報の作成、認証コードの変更および
認証メール送信を行わない。

### 14.2 503への変換対象

- RedisConnectionFailureException
- QueryTimeoutException
- 通信障害を原因として含むRedisSystemException

RedisSystemExceptionについては
Cause Chainに以下の例外型が存在するかを確認する。

- SocketException
- SocketTimeoutException
- ClosedChannelException
- RedisConnectionFailureException
- QueryTimeoutException

### 14.3 実際のRedis接続障害

実Redis障害統合テストにおいて、
Redisコンテナ停止直後に以下の例外が発生した。

```text
RedisSystemException
  └─ io.lettuce.core.RedisException
       └─ java.net.SocketException: Connection reset
```

当初はHTTP 500が返却されていたが、
Cause Chainによる通信障害判定を追加し、
HTTP 503へ変換するように改善した。

例外メッセージの文字列比較には依存しない。

すべてのRedisSystemExceptionを
HTTP 503に変換することはしない。

### 14.4 想定外のエラー

以下の場合はHTTP 500として処理する。

- 不正なRedis Counter
- Lua Script実行エラー
- 通信障害以外のRedisSystemException
- その他の想定外の内部エラー

503および500のいずれの場合も、
制限確認に失敗したリクエストは許可しない。

タイムアウト時にはRedis側で命令が実行済みか
確定できない場合がある。

Counterの自動復元および
アプリケーションによる無条件の再試行は行わない。

## 15. クラス構成

| クラス                         | 役割                         |
| ------------------------------ | ---------------------------- |
| AuthRateLimitProperties        | 設定値の管理・検証           |
| AuthRateLimitConfig            | Rate Limiting設定の登録      |
| AuthRateLimitEndpoint          | 対象APIの定義                |
| RateLimitScope                 | IP / EMAILの定義             |
| RateLimitIdentifierHasher      | HMAC識別子生成               |
| RateLimitResult                | 許可・拒否および待機時間     |
| AuthRateLimitRepository        | Redis Lua Script実行         |
| AuthRateLimitService           | 制限ポリシーの選択・障害処理 |
| ClientIpResolver               | クライアントIP解決           |
| AuthRateLimitFilter            | IP単位の制限                 |
| AuthRateLimitExceededException | 制限超過例外                 |
| AuthController                 | メールアドレス単位の制限     |
| SecurityConfig                 | Filter Chainへの登録         |
| SecurityErrorResponseWriter    | Filter内のエラー応答         |
| GlobalExceptionHandler         | MVC内のエラー応答            |
| AuthErrorCode                  | エラーコード定義             |

## 16. 環境設定

### 16.1 環境変数

| 環境変数                        | 必須 | 内容                        |
| ------------------------------- | ---- | --------------------------- |
| AUTH_RATE_LIMIT_HMAC_SECRET     | 必須 | Rate Limiting専用HMAC秘密鍵 |
| AUTH_RATE_LIMIT_TRUSTED_PROXIES | 任意 | 信頼できるProxyのIPアドレス |

秘密鍵生成：

```bash
openssl rand -base64 32
```

プロジェクトルートの.envに設定する。

```dotenv
AUTH_RATE_LIMIT_HMAC_SECRET=生成した秘密鍵
AUTH_RATE_LIMIT_TRUSTED_PROXIES=172.30.54.10
```

EMAIL_VERIFICATION_HMAC_SECRETとは
異なる秘密鍵を使用する。

既存の.envを上書きしない。

IntelliJ IDEAから直接起動する場合も
AUTH_RATE_LIMIT_HMAC_SECRETを設定する。

Proxyを使用しない直接起動環境では、
信頼Proxyの設定は不要である。

同じRedisを使用する実行環境間では
同一用途のHMAC秘密鍵を統一する。

### 16.2 Redis Repository自動検出

本プロジェクトはStringRedisTemplateおよび
Lua ScriptによってRedisデータを管理する。

Spring Data Redis Repositoryの
自動検出を無効化する。

```yaml
spring:
    data:
        redis:
            repositories:
                enabled: false
```

Spring Data JPA Repositoryおよび
RedisTemplateの利用には影響しない。

### 16.3 データベース

Rate Limitingのための新規MySQLテーブルおよび
Flyway Migrationは追加しない。

## 17. テスト設計

### 17.1 テストクラス

| テストクラス                             | 主な検証対象               |
| ---------------------------------------- | -------------------------- |
| AuthRateLimitPropertiesTest              | 設定値検証                 |
| RateLimitIdentifierHasherTest            | HMAC識別子                 |
| RateLimitResultTest                      | 許可・拒否、秒単位への変換 |
| AuthRateLimitRepositoryUnitTest          | Lua引数、戻り値、異常状態  |
| AuthRateLimitRepositoryIntegrationTest   | 実Redis、TTL、同時実行     |
| AuthRateLimitServiceTest                 | ポリシー選択、障害処理     |
| ClientIpResolverTest                     | IP正規化、信頼Proxy        |
| AuthRateLimitFilterTest                  | IP制限、Filter処理         |
| AuthControllerTest                       | メール単位の制限           |
| GlobalExceptionHandlerTest               | HTTPエラー応答             |
| AuthRateLimitIntegrationTest             | API全体連携                |
| AuthRateLimitRedisFailureIntegrationTest | 実Redis通信障害            |

### 17.2 主な検証項目

- IP・メール・APIごとのCounter分離
- HMAC計算結果および秘密鍵検証
- 制限回数とTTLの維持
- 100件の同時リクエストに対する最大10件の許可
- 制限期間満了後の再受付
- IP制限とCSRF検証の順序
- 不正入力時のメール制限未消費
- IPヘッダー偽装への対策
- メールアドレス正規化
- Filterの重複実行防止
- 429およびRetry-After
- Redis障害時の503
- 不正なRedisデータに対する500
- Connection resetの回帰テスト
- 制限超過時のDB更新・メール送信防止
- 既存の会員登録・メール認証・再発行の回帰テスト

### 17.3 実Redis障害テスト

テスト専用Redisコンテナを使用する。

Redis CLIENT PAUSEによって
実際のコマンドタイムアウトを発生させる。

また、Redisコンテナを停止し、
実際の接続障害時のエラーレスポンスを検証する。

他のテストへの影響を防止するため、
障害テスト終了後にApplicationContextを破棄する。

通常の開発用Redisおよび本番Redisを
停止するテストではない。

### 17.4 テスト実行

Dockerを起動した状態で実行する。

```bash
cd backend

./gradlew spotlessCheck
./gradlew clean build jacocoTestReport
```

Rate Limiting関連の統合テスト：

```bash
./gradlew test \
  --tests "com.sisa.domain.auth.service.AuthRateLimitIntegrationTest" \
  --tests "com.sisa.domain.auth.service.AuthRateLimitRedisFailureIntegrationTest"
```

### 17.5 テスト実行結果

2026-12-12、Issue #54実装後に
ローカル環境で全テストおよびGradle Buildを実行した。

実Redis障害テストで発見されたConnection resetへの
例外処理を改善し、再検証を実施した。

最終的な実行件数、失敗件数および実行時間は
Gradleテストレポートを参照する。

### 17.6 コードカバレッジ

2026-12-12のJaCoCo計測結果：

| 項目                 | カバー済み | 全体 | 未実行 | カバレッジ |
| -------------------- | ---------: | ---: | -----: | ---------: |
| Instruction Coverage |       3054 | 3125 |     71 |     97.73% |
| Branch Coverage      |        255 |  272 |     17 |     93.75% |
| Line Coverage        |        695 |  715 |     20 |     97.20% |
| Method Coverage      |        163 |  165 |      2 |     98.79% |
| Class Coverage       |         63 |   63 |      0 |    100.00% |

### 17.7 パッケージ別カバレッジ

| パッケージ                        | Instruction | Branch |
| --------------------------------- | ----------: | -----: |
| com.sisa.domain.auth.repository   |        100% |   100% |
| com.sisa.domain.auth.config       |        100% |   100% |
| com.sisa.domain.auth.ratelimit    |         96% |   100% |
| com.sisa.domain.auth.service      |         99% |    97% |
| com.sisa.domain.auth.controller   |        100% |    N/A |
| com.sisa.domain.auth.validation   |        100% |   100% |
| com.sisa.domain.auth.verification |         96% |   100% |
| com.sisa.global.security          |         98% |    86% |
| com.sisa.global.error             |         88% |    63% |

パッケージ別の値はJaCoCo HTMLレポートの
表示値を記載している。

全体の値はカバー済み件数と全体件数から
小数点以下第2位まで算出している。

JaCoCoはRedis Lua Scriptのカバレッジを
直接計測しない。

Lua Scriptの正当性については
実Redisを利用した統合テストで検証する。

### 17.8 テストレポート

Gradle：

```text
backend/build/reports/tests/test/index.html
```

JaCoCo：

```text
backend/build/reports/jacoco/test/html/index.html
```

XML：

```text
backend/build/reports/jacoco/test/jacocoTestReport.xml
```

## 18. 開発環境での動作確認

### 18.1 Docker Compose

```bash
docker compose config --quiet
docker compose up -d --build --wait --wait-timeout 180
docker compose ps
```

### 18.2 Health Check

```bash
curl -i http://localhost:28080/api/health
```

### 18.3 IP単位の制限

既存Counterが存在しない状態で、
CSRFトークンを含まない会員登録リクエストを送信する。

```bash
for i in {1..11}; do
  curl -s -o /dev/null \
    -w "HTTP Status: %{http_code}\n" \
    -X POST \
    http://localhost:28080/api/auth/signup
done
```

期待結果：

- 1〜10回目：403
- 11回目：429
- Error Code：AUTH_RATE_LIMIT_EXCEEDED
- Retry-Afterヘッダーあり

### 18.4 メールアドレス単位の制限

CSRF Cookieおよびトークンを取得し、
存在しない同一メールアドレスに対して
メール認証APIを11回呼び出す。

期待結果：

- 1〜10回目：400 / AUTH_EMAIL_VERIFICATION_FAILED
- 11回目：429 / AUTH_RATE_LIMIT_EXCEEDED
- メールアドレスを大文字に変更しても制限を維持する。

上記はデフォルト設定および既存Counterが
存在しない状態を前提とする。

## 19. フロントエンド連携

| エラー                                  | クライアント側の処理方針                    |
| --------------------------------------- | ------------------------------------------- |
| AUTH_RATE_LIMIT_EXCEEDED                | Retry-Afterに従って再操作可能時間を案内する |
| AUTH_RATE_LIMIT_UNAVAILABLE             | 一時的なサービス障害を案内する              |
| AUTH_VERIFICATION_ATTEMPTS_EXCEEDED     | 認証コード再発行を案内する                  |
| AUTH_VERIFICATION_RESEND_COOLDOWN       | 時間をおいて再操作するよう案内する          |
| AUTH_VERIFICATION_RESEND_LIMIT_EXCEEDED | 制限期間経過後の操作を案内する              |
| COMMON_INTERNAL_SERVER_ERROR            | 一般的なエラーメッセージを表示する          |

HTTP 429、503、500および通信切断時に、
無条件で自動再試行しない。

内部エラー、秘密鍵、認証情報等を
画面に表示しない。

本Issueではフロントエンド画面の実装は行わない。

## 20. セキュリティおよび制約事項

本機能は認証関連APIの濫用を抑制するための
アプリケーションレベルの対策である。

Rate Limitingのみですべての攻撃を
防止できるものではない。

以下の課題については後続対応とする。

- 分散IPからの大量リクエストへの対策
- システム全体の認証メール送信数制限
- 不正登録およびアカウント列挙対策
- 安全な未認証アカウント復旧
- WAFおよびCAPTCHAの導入検討
- 本番環境におけるProxy信頼境界の設計
- Redis障害監視および可用性の改善
- 複数Backendインスタンスを用いた負荷試験
- HTTPSおよびCookie属性の確認

メールアドレス単位の制限は、
第三者による特定メールアドレスへの
一時的なサービス利用妨害に悪用される可能性がある。

必要な追加対策が完了するまでは
開発・テスト環境での利用を前提とする。

## 21. 関連ドキュメント

- [会員・認証API設計書](api-design.md)
- [会員・認証データベース設計書](database-design.md)
- [会員登録・メール認証連携設計書](signup-flow.md)
- [メール認証コード管理基盤](email-verification.md)
- [メールアドレス認証・会員有効化設計書](email-verification-flow.md)
- [メール認証コード再発行・再送信設計書](email-verification-resend-flow.md)
- [README](../../README.md)

## 22. 関連Issue

- #34 メールアドレス・パスワードによる会員登録API
- #37 共通メール送信基盤
- #39 メール認証コード管理基盤
- #43 会員登録APIと認証メール送信の連携
- #48 メールアドレス認証・会員有効化
- #52 メール認証コード再発行・再送信
- #54 認証関連APIのRate Limitingおよび不正リクエスト対策

## 23. 変更履歴

| 日付       | 内容                                              | 関連Issue |
| ---------- | ------------------------------------------------- | --------- |
| 2026-12-12 | Rate Limiting設計・実装ガイド作成                 | #54       |
| 2026-12-12 | 実Redis接続障害時の例外処理および回帰テストを反映 | #54       |
| 2026-12-13 | Localログインへの試行制限適用 | #62 |

## 24. Issue #62：Localログインへの適用

IPは30回/1分、正規化メールは5回/5分。成功・失敗を問わず有効な試行を集計し、成功時に初期化しない。IP制限はCSRF・入力検証より先、メール制限は入力検証後。Redis Lua Script、HMAC-SHA256、Fixed Windowを再利用し、Redis障害時はFail Closedとする。永続的アカウントロックではない。

Key：`auth:rate-limit:ip:login:{identifierHash}` / `auth:rate-limit:email:login:{identifierHash}`。

ログインAPIの実Redis統合テストで成功・失敗の合算、IP・メール制限、並行リクエスト、制限超過時のToken未発行、CSRF・入力不正時のメールカウンター未消費、Redis障害時の503を確認した。

Issue #62のRate Limiting関連テスト：229件成功（9クラス、ローカルXML）。第17章のIssue #54計測値は保持する。

- [Localログイン設計・実装ガイド](local-login.md)

## 25. Issue #85：Refresh APIへの適用

POST /api/auth/refreshはIPのみ60回/1分（`app.auth.rate-limit.refresh.ip`）。`IpOnlyEndpointPolicy` を用い、メール単位制限は設定・実行しない。IP制限はCSRF・Cookie検証より先に適用する。Keyは `auth:rate-limit:ip:refresh:{identifierHash}`。制限超過は429とRetry-After、Redis通信障害は503 `AUTH_RATE_LIMIT_UNAVAILABLE` でRotationを行わない。

実Redis・MySQL統合テストおよび既存Redis障害試験の拡張により検証済み。最新の集計は [Refresh Token更新API設計・実装ガイド](refresh-api.md) を参照する。

<!-- issue85-docs:v1 -->

## 26. Issue #92：Logout APIへの適用

`POST /api/auth/logout` はIP専用のRate Limiting対象とする。

| 項目 | 設定 |
| --- | --- |
| Endpoint | LOGOUT |
| 設定Prefix | app.auth.rate-limit.logout.ip |
| Max Requests | 60 |
| Window | 1m |
| Email Scope | 対象外 |

Key: `auth:rate-limit:ip:logout:{identifierHash}`

Login、Refreshとは独立したCounterを使用する。
既存Fixed Window、HMAC、信頼Proxyの処理を再利用する。

Cookieの欠落や不正にかかわらず、
CSRF・Family失効処理より先にIP制限を適用する。

429時はRetry-After、Redis通信障害時は503
`AUTH_RATE_LIMIT_UNAVAILABLE` を返す。
LogoutServiceを呼び出さず、Refresh Cookieを削除しない。

実RedisのTimeoutおよびConnection Failureを
AuthRateLimitRedisFailureIntegrationTestで検証する。

詳細：[ログアウトAPI設計・実装ガイド](logout-api.md)。

<!-- issue92-docs:v1 -->

## 27. Issue #100：Google認証APIへの適用

両APIは `IpOnlyEndpointPolicy` を使用する。各IP・各Endpointで独立したFixed Window（30回/1分）を管理する。未検証ID Tokenのメールアドレスは制限識別子に使用しない。既存HMAC-SHA256、信頼Proxy、Redis Lua Scriptを再利用し、CSRFより先に実行する。

| Endpoint | 設定Prefix | Redis Key |
| --- | --- | --- |
| GOOGLE_CHALLENGE | app.auth.rate-limit.google-challenge.ip | auth:rate-limit:ip:google-challenge:{identifierHash} |
| GOOGLE_LOGIN | app.auth.rate-limit.google-login.ip | auth:rate-limit:ip:google-login:{identifierHash} |

制限超過は429とRetry-After、Redis通信障害は503 `AUTH_RATE_LIMIT_UNAVAILABLE`。認証・Challenge発行を実行しない。GoogleとLocalログインのカウンター分離、異なるIPの分離、CSRF前の制限、実Redis障害を統合テストで検証済み。共有NAT下の利用状況・本番負荷を踏まえた閾値調整は後続課題。

詳細：[Google認証設計・実装ガイド](google-authentication.md)。

<!-- issue100-docs:v1 -->

## 28. Issue #134：会社コンテキストAPIへの適用

`TENANT_CONTEXT` の `app.auth.rate-limit.tenant-context.ip` は既定30回/1分。POSTとDELETEは同一IP・同一 `auth:rate-limit:ip:tenant-context:{identifierHash}` を共有する。他Endpointとは独立。メール単位制限なし。CSRF・JWT・Body検証前に評価し、超過は429 + Retry-After、Redis通信障害は503 AUTH_RATE_LIMIT_UNAVAILABLE。実Redisを用いた共有カウンターとFail Closedを検証済み。詳細：[会社コンテキストAPI設計・Frontend連携ガイド](tenant-context-api.md)。
