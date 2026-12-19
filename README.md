# sisa_final_project

K-Moveの日本IT就職研修における最終チームプロジェクトです。

現在、チーム共通の開発環境の構築を完了し、
各ドメインの設計および機能実装を進めています。

## 技術スタック

| 分類               | 技術                      | バージョン・備考                |
| ------------------ | ------------------------- | ------------------------------- |
| バックエンド       | Java（Eclipse Temurin）   | 25.0.5.1+2 LTS                  |
| バックエンド       | Spring Boot               | 4.1.3                           |
| バックエンド       | Spring Data JPA / Lombok  | Spring Bootの依存関係管理に準拠 |
| バックエンド       | Gradle Wrapper            | 9.9.3                           |
| フロントエンド     | Node.js                   | 26.15.0 LTS                     |
| フロントエンド     | React / Vite / Axios      | `frontend/package.json` 参照    |
| データベース       | MySQL                     | 8.4 LTS                         |
| インフラ           | Docker / Docker Compose   | —                               |
| インフラ           | Nginx                     | `compose.yaml` 参照             |
| データベース       | Redis                     | 8.4.x                           |
| DBマイグレーション | Flyway                    | Spring Bootの依存関係管理に準拠 |
| テスト             | JUnit / Mockito / AssertJ | 単体テスト・統合テスト          |
| テスト             | Testcontainers            | MySQL・Redis・SMTPのテスト環境  |
| コードカバレッジ   | JaCoCo                    | 0.8.14                          |
| コードフォーマット | Spotless                  | 8.12.0                          |
| コーディング規約   | Google Java Format        | 1.36.1                          |
| エディタ設定       | EditorConfig              | 共通編集設定                    |
| バックエンド       | Spring Mail               | Spring Bootの依存関係管理に準拠 |
| バックエンド | Spring Security OAuth2 JOSE / Nimbus JOSE + JWT | Spring Bootの依存関係管理に準拠 |
| インフラ           | Mailpit                   | 開発用SMTPサーバー              |

Javaのビルド用・実行用イメージは
`backend/Dockerfile`で管理します。

Spring Bootのバージョンは`backend/build.gradle`、
Gradleのバージョンは
`backend/gradle/wrapper/gradle-wrapper.properties`で管理します。

Node.jsのバージョンはプロジェクトルートの`.nvmrc`、
Docker環境では`frontend/Dockerfile`で管理します。

GitHub Actionsでは`.nvmrc`を参照し、
ローカル開発環境とCI環境のバージョンを統一します。

フロントエンドの依存関係については、
`frontend/package.json`および
`frontend/package-lock.json`を参照してください。

Docker Composeで使用する各サービスのバージョンは、
`compose.yaml`で管理します。

## セキュリティ・依存関係の管理

本プロジェクトでは、開発環境および実行環境の安全性と安定性を維持するため、JDKやフレームワークのセキュリティ情報・リリース情報を確認し、必要に応じてアップデートを行います。

依存関係の更新は原則としてGitHub Issueで管理し、動作確認を行ったうえでPull Requestを通じて反映します。

### 更新履歴

| 更新日     | 対象                        | 更新内容                                         | 関連Issue・PR |
| ---------- | --------------------------- | ------------------------------------------------ | ------------- |
| 2026-11-30 | Eclipse Temurin             | 25.0.5.1+2へのセキュリティパッチ適用             | #2            |
| 2026-11-30 | Spring Boot                 | 4.1.2 → 4.1.3                                    | #2            |
| 2026-12-10 | Gradle Wrapper              | 9.8.2 → 9.9.3                                    | #18、#46      |
| 2026-12-10 | Nginx                       | 1.30.6-alpine → 1.31.0-alpine                    | #14、#46      |
| 2026-12-10 | ESLint                      | 10.15.0 → 10.16.0                                | #17、#46      |
| 2026-12-10 | @vitejs/plugin-react        | 6.3.0 → 6.3.1                                    | #19、#46      |
| 2026-12-10 | eslint-plugin-react-refresh | 0.5.7 → 0.5.8                                    | #21、#46      |
| 2026-12-10 | Node.js                     | 24 LTS → 26.15.0 LTS                             | #46           |
| 2026-12-10 | Docker Compose              | Backend Health Checkおよびサービス起動順序の改善 | #46           |

### 2026-11-30の更新

ローカル開発環境に加え、
Dockerのビルド用JDKおよび実行用JREイメージを更新しました。

Gradleビルド、テスト、Dockerイメージの再ビルド、
MySQL接続およびHealth Checkを確認しました。

### 2026-12-10の更新

Dependabotによる複数の依存関係更新を反映しました。

また、以下の開発環境改善を行いました。

- Node.jsのバージョンを26.15.0 LTSに統一
- .nvmrcによるNode.jsバージョン管理
- GitHub Actionsでの.nvmrc参照
- Backend Runtimeイメージへのcurl追加
- Spring Boot Actuatorを利用したBackend Health Check
- Nginxの起動条件の改善
- Docker Compose環境の動作検証
- 既存の会員登録・メール認証連携機能の動作検証

Spring BootおよびRedisのバージョン更新については、
既存機能への影響を考慮し、今回は保留しています。

詳細については以下のドキュメントを参照してください。

- [依存関係更新・開発環境検証報告書（2026-12-10）](docs/maintenance/dependency-update-2026-12-10.md)

### セキュリティ情報の確認先

- [Eclipse Adoptium](https://adoptium.net/)
- [Spring Security Advisories](https://spring.io/security)

## プロジェクト情報

- Spring Bootプロジェクト名（仮）：`finalProject`
- ベースパッケージ：`com.sisa`
- データベース名：`final_project`

## ローカル開発環境

Docker Composeを使用して、以下のサービスを起動します。

| サービス | 役割                                                                             |
| -------- | -------------------------------------------------------------------------------- |
| nginx    | 画面とAPIへのリクエストを振り分けるリバースプロキシ                              |
| frontend | React / Viteの開発サーバー                                                       |
| backend  | Spring Bootアプリケーション                                                      |
| mysql    | MySQLデータベース                                                                |
| redis    | メール認証コードや認証セッションなどの一時データを管理するインメモリデータベース |
| mailpit  | 開発用SMTPサーバーおよびメール確認用Web UI                                       |

本構成はローカル開発用です。

### 必要なもの

- Git
- Docker Desktop、またはDocker EngineとDocker Compose
- このリポジトリへのアクセス権限

Dockerでビルド・実行する場合、ホスト側へのJDK・Node.js・MySQLのインストールは不要です。

IDEでのJava開発やローカルでのnpm操作を行う場合は、別途JDK 25・26.15.0 LTSを用意してください。JDKは技術スタックに記載したセキュリティパッチ適用済みのバージョンを推奨します。

Node.jsのバージョンは、プロジェクトルートの
`.nvmrc`で管理します。

以下のコマンドは、macOS・Linuxのターミナル、またはWindowsのGit Bashで実行します。

### 初回セットアップ

#### 1. リポジトリを取得する

```bash
git clone https://github.com/sisa-it-1/sisa_final_project.git
cd sisa_final_project
```

以降のコマンドは、特に指定がない限り、`compose.yaml` があるプロジェクトのルートディレクトリで実行してください。

#### 2. 環境変数を設定する

##### 2-1. 環境変数ファイルの作成

初回のみ、設定ファイルのひな形をコピーします。

```bash
cp .env.example .env
```

既に `.env` ファイルが存在する場合は、
上記のコマンドを実行する必要はありません。

既存の設定を上書きしないように注意してください。

##### 2-2. MySQL・Redisのパスワード設定

`.env` を開き、次の項目にそれぞれ異なるパスワードを設定してください。

- `MYSQL_PASSWORD`：アプリケーション用DBユーザーのパスワード
- `MYSQL_ROOT_PASSWORD`：MySQL管理者のパスワード
- `REDIS_PASSWORD`：Redis接続用のパスワード

既存の開発環境を使用している場合は、
設定済みのMySQL・Redisのパスワードを変更する必要はありません。

##### 2-3. メール認証用HMAC秘密鍵の設定

メール認証コードの安全性を確保するため、
HMAC-SHA256による認証コードの保護を行います。

以下のコマンドで32バイトのランダムな秘密鍵を生成してください。

```bash
openssl rand -base64 32
```

生成した値をプロジェクトルートの `.env` に設定します。

```dotenv
EMAIL_VERIFICATION_HMAC_SECRET=生成した秘密鍵
```

秘密鍵は各自の独立した開発環境で生成してください。

- 秘密鍵はBase64形式とする。
- デコード後の鍵長は32バイト以上とする。
- 実際の秘密鍵をGitHubにコミットしない。
- 秘密鍵をチャットやログなどに公開しない。
- 設定済みの秘密鍵を起動のたびに再生成する必要はない。

秘密鍵を変更した場合、
変更前に発行されたメール認証コードは検証できなくなります。

###### Rate Limiting用HMAC秘密鍵の設定（Issue #54）

認証関連APIのRate Limitingでは、
メールアドレスおよびIPアドレスの保護のため、
専用のHMAC-SHA256秘密鍵を使用します。

メール認証用とは異なる秘密鍵を生成してください。

```bash
openssl rand -base64 32
```

プロジェクトルートの `.env` に追加します。

```dotenv
AUTH_RATE_LIMIT_HMAC_SECRET=生成した秘密鍵
AUTH_RATE_LIMIT_TRUSTED_PROXIES=172.30.54.10
```

- メール認証用HMAC秘密鍵とは異なる値を使用する。
- デコード後32バイト以上のBase64形式とする。
- 秘密鍵をGitHubにコミットしない。
- 起動のたびに秘密鍵を再生成しない。
- 同じRedisを利用する実行環境では同一用途の秘密鍵を使用する。

Docker ComposeではNginxの固定IPアドレスを
信頼できるProxyとして設定します。

Proxyを使用しないIntelliJ IDEAからの直接起動では、
信頼Proxyの設定は不要です。

###### JWT Access Token用秘密鍵の設定（Issue #56）

メール認証用・Rate Limiting用とは異なる独立した秘密鍵を生成します。

```bash
openssl rand -base64 32
```

生成した値を `.env` に追加します。

```dotenv
JWT_ACCESS_TOKEN_SECRET=生成した秘密鍵
```

- Base64形式、デコード後32バイト以上とする。
- 既存の `.env` を上書きしない。秘密鍵をGit、ログ、チャット等に公開しない。
- 同じAccess Tokenを検証するBackendでは同じJWT秘密鍵を設定する。
- 鍵を変更すると旧鍵で署名したAccess Tokenは検証できなくなる。
- 起動のたびに再生成せず、テスト専用の固定鍵を開発・本番環境で使用しない。

###### Refresh Token Cookie設定（Issue #62）

`AUTH_REFRESH_COOKIE_SECURE` は任意（未設定時true）。ローカルHTTPの場合のみ、既存 `.env` またはIntelliJ IDEAの実行構成に以下を追加する。

```dotenv
AUTH_REFRESH_COOKIE_SECURE=false
```

本番ではHTTPSと `true` を必須とする。既存のJWT/HMAC秘密鍵は独立して管理し、`.env`・Password・Token原文をGitやログに公開しない。

##### 2-4. 既存の開発環境を使用している場合

既存の開発環境を使用しているメンバーは、
`.env.example` に追加された環境変数を
各自の `.env` に反映してください。

Issue #39、#54、#56および#62の変更を取得した後は、
以下の環境変数を確認してください。

| 環境変数                        | 説明                               | 必須 |
| ------------------------------- | ---------------------------------- | ---- |
| EMAIL_VERIFICATION_HMAC_SECRET  | メール認証コード保護用のHMAC秘密鍵 | 必須 |
| AUTH_RATE_LIMIT_HMAC_SECRET     | Rate Limiting用のHMAC秘密鍵        | 必須 |
| AUTH_RATE_LIMIT_TRUSTED_PROXIES | 信頼できるProxyのIPアドレス        | 任意 |
| JWT_ACCESS_TOKEN_SECRET | JWT Access Token署名・検証用秘密鍵 | 必須 |
| AUTH_REFRESH_COOKIE_SECURE | Refresh Token CookieのSecure属性（デフォルトtrue） | 任意 |

既存の `.env` を `.env.example` で上書きせず、
不足している環境変数のみを追加してください。

設定後、以下のコマンドでComposeの設定を確認できます。

```bash
docker compose config --quiet
```

##### 2-5. IntelliJ IDEAから直接起動する場合

IntelliJ IDEAからSpring Bootを直接起動する場合は、
既存のDataSource・Redis・SMTPの設定に加え、
実行構成の環境変数にも以下の項目を追加してください。

```dotenv
EMAIL_VERIFICATION_HMAC_SECRET=メール認証用秘密鍵
AUTH_RATE_LIMIT_HMAC_SECRET=Rate Limiting用秘密鍵
JWT_ACCESS_TOKEN_SECRET=JWT用秘密鍵
# ローカルHTTPの場合のみ
AUTH_REFRESH_COOKIE_SECURE=false
```

Docker ComposeとIntelliJ IDEAで同じRedisを使用する場合は、
同一のHMAC秘密鍵を設定してください。
同じAccess Tokenを検証する場合はJWT秘密鍵も一致させてください。

Docker Composeを利用する場合は、
プロジェクトルートの `.env` に設定した値が
Backendコンテナへ渡されるため、追加設定は不要です。

##### 2-6. 注意事項

- `.env` はGit管理対象外です。
- 実際のパスワードや秘密鍵を `.env.example` に記載しないでください。
- `.env.example` はチーム共通の環境変数のひな形として管理します。
- 必須の環境変数が設定されていない場合、Docker ComposeまたはSpring Bootの起動に失敗します。
- 同一の実行環境で複数のBackendインスタンスを稼働させる場合は、同一のHMAC秘密鍵を使用してください。
- テスト専用の固定秘密鍵を通常の開発環境や本番環境で使用しないでください。

#### 3. Dockerを起動して、全サービスを立ち上げる

Docker Desktopを使用する場合は、
先にアプリを起動してください。

```bash
docker compose config --quiet
docker compose up -d --build --wait --wait-timeout 180
docker compose ps
````

初回はイメージと依存ライブラリのダウンロードに
時間がかかる場合があります。

`--wait`オプションを使用することで、
各サービスが起動し、Health Checkが設定されている
サービスが正常状態になるまで待機します。

起動後、以下の状態を確認してください。

| サービス | 確認する状態      |
| -------- | ----------------- |
| mysql    | healthy           |
| redis    | healthy           |
| backend  | healthy           |
| frontend | healthy           |
| mailpit  | running / healthy |
| nginx    | running           |

BackendはMySQLおよびRedisのHealth Checkが
正常になった後に起動します。

NginxはBackendおよびFrontendのHealth Checkが
正常になった後に起動します。

正常に起動しない場合は、
以下のコマンドでコンテナの状態およびログを確認してください。

```bash
docker compose ps -a
docker compose logs --tail=100 backend
docker compose logs --tail=100 frontend
docker compose logs --tail=100 nginx
```

既存のMySQLおよびRedisのデータを維持するため、
通常の再起動や再ビルドでは
`docker compose down -v`を実行しないでください。

#### 4. API接続を確認する

```bash
curl -i http://localhost:28080/api/health
```

HTTPステータスが `200` で、レスポンスに `"status":"UP"` が含まれていれば正常です。`groups` などの追加項目が含まれる場合もあります。

#### 5. ブラウザで画面を確認する

[http://localhost:28080](http://localhost:28080) を開きます。

「バックエンド接続確認」ボタンを押し、以下が表示されることを確認してください。

```text
API・DBの状態：UP
```

Docker 環境の画面と認証には、Nginx 経由の `http://localhost:28080` を使用します。
独立 Vite の認証 URL は `http://127.0.0.1:5174` です。詳しくは[フロントエンド開発ガイド](frontend/README.md#fe-09-の認証を使う場合)を参照してください。

### サービス起動順序

Docker Composeのdepends_onおよびHealth Checkによって、
各サービスの起動条件を管理しています。

```mermaid
flowchart TD
    M["MySQL"] -->|healthy| B["Backend"]
    R["Redis"] -->|healthy| B

    B -->|healthy| N["Nginx"]
    F["Frontend"] -->|healthy| N

    P["Mailpit"]

    N --> U["Client"]
```

Mailpitは独立したサービスとして起動します。

BackendはSMTP障害が発生した場合でも、
会員情報の登録および障害処理を行う設計であるため、
Mailpitを必須の起動依存関係には含めていません。

### Health Check

| サービス | 確認方法                     |
| -------- | ---------------------------- |
| MySQL    | SELECT 1                     |
| Redis    | 認証付きPING                 |
| Backend  | Spring Boot Actuator         |
| Frontend | Node.js fetchによるHTTP接続  |
| Mailpit  | HTTP Ready Endpoint          |
| Nginx    | nginx -tおよび実際のHTTP接続 |

BackendのHealth Checkでは、
コンテナ内部から以下のエンドポイントにアクセスします。

```text
http://127.0.0.1:8080/actuator/health
```

Spring Boot ActuatorのHTTP応答を利用して、
アプリケーションの状態を確認します。

Backend Runtimeイメージには、
HTTP Health Checkを実行するためのcurlを追加しています。

アプリケーションは引き続き
非rootユーザー（UID/GID: 10001）で実行します。

なお、depends_onによる起動順序制御は、
サービスの起動時に適用されます。

実行中にBackendがunhealthyになった場合に、
Nginxが自動停止することを保証するものではありません。

Health Checkの失敗だけでコンテナが
自動再起動するわけではないため、
障害時にはログやコンテナの状態を確認してください。

## 接続先

以下は `.env.example` の初期値です。

| 用途                                         | 接続先                                 |
| -------------------------------------------- | -------------------------------------- |
| アプリケーション画面                         | http://localhost:28080                 |
| Nginx経由のヘルスチェック                    | http://localhost:28080/api/health      |
| バックエンド直接確認                         | http://localhost:28081/actuator/health |
| 旧フロントエンド URL（Nginx にリダイレクト） | http://localhost:25173                 |
| ホスト側からのMySQL接続                      | 127.0.0.1:23306                        |
| コンテナ間のMySQL接続                        | mysql:3306                             |
| ホスト側からのRedis接続                      | 127.0.0.1:26379                        |
| コンテナ間のRedis接続                        | redis:6379                             |
| IntelliJから直接起動した場合のヘルスチェック | http://localhost:8080/actuator/health  |
| Mailpit Web UI                               | http://localhost:28025                 |
| ホスト側からのSMTP接続                       | 127.0.0.1:21025                        |
| コンテナ間のSMTP接続                         | mailpit:1025                           |

MySQLの初期設定は以下のとおりです。

- データベース名：`final_project`
- アプリケーション用ユーザー：`final_user`
- パスワード：各自の `.env` に設定した `MYSQL_PASSWORD`

`http://127.0.0.1:28080` と旧フロントエンドポートの画面 URL は、パスとクエリーを保って `http://localhost:28080` に移動します。
`.env` の `NGINX_PORT` を変更すると Docker の認証 URL とリダイレクト先も同じポートに変わります。
`FRONTEND_PORT` は旧 URL の受付ポートです。

## リクエストの流れ

| リクエスト                 | Nginxの転送先                  |
| -------------------------- | ------------------------------ |
| `/` および画面関連ファイル | `frontend:5173`                |
| `/api/health`              | `backend:8080/actuator/health` |
| その他の `/api/...`        | `backend:8080/api/...`         |

Axiosの共通設定は `frontend/src/api/client.js` にあります。

`baseURL` には `/api` を指定しています。画面とAPIに同じオリジンでアクセスするため、通常の画面操作はNginx経由で行ってください。

一般のAPIでは、Nginxは `/api` を削除せず、そのままバックエンドに転送します。

## 日常の操作

| 操作                                 | コマンド                                           |
| ------------------------------------ | -------------------------------------------------- |
| 起動                                 | `docker compose up -d`                             |
| ビルドして起動                       | `docker compose up -d --build`                     |
| 状態確認                             | `docker compose ps`                                |
| 一時停止                             | `docker compose stop`                              |
| コンテナとネットワークを削除して終了 | `docker compose down`                              |
| 全サービスのログ確認                 | `docker compose logs --tail=100 -f`                |
| バックエンドのログ確認               | `docker compose logs --tail=100 -f backend`        |
| Nginxのログ確認                      | `docker compose logs --tail=100 -f nginx`          |
| コンテナ内のJavaバージョン確認       | `docker compose exec backend java -version`        |
| 全サービスの起動および正常状態の待機 | `docker compose up -d --wait --wait-timeout 180`   |
| Backend Health Check                 | `curl -i http://localhost:28081/actuator/health`   |
| Nginx経由のHealth Check              | `curl -i http://localhost:28080/api/health`        |
| Node.jsバージョン確認                | `docker compose exec frontend node --version`      |
| Nginxバージョン確認                  | `docker compose exec nginx nginx -v`               |
| Nginx設定確認                        | `docker compose exec nginx nginx -t`               |
| Redisバージョン確認                  | `docker compose exec redis redis-server --version` |

ログ表示は `Ctrl + C` で終了できます。ログ表示を終了しても、コンテナは停止しません。

## コード・設定変更の反映

### フロントエンドのソース変更

次のファイル・ディレクトリはホストとコンテナを接続しています。

- `frontend/src/`
- `frontend/public/`
- `frontend/index.html`
- `frontend/vite.config.js`

ReactコンポーネントやCSSの変更は、通常、保存すると画面に反映されます。

### バックエンドの変更

Javaコード、リソース、Gradle設定などを変更した場合は、再ビルドしてください。

```bash
docker compose up -d --build backend
```

現在のバックエンド構成では、ソース変更は自動反映されません。

### JDK・ベースイメージの更新

JDKのセキュリティパッチなど、バックエンドのベースイメージを更新した場合は、変更を取得したうえで以下を実行してください。

```bash
docker compose build --pull --no-cache backend
docker compose up -d
docker compose ps
docker compose exec backend java -version
curl -i http://localhost:28080/api/health
```

IDEやローカルGradleを使用する場合は、ホスト側のJDK、IDEのProject SDKおよびGradle JVMも更新してください。

### フロントエンドの依存関係・ビルド設定の変更

`package.json`、`package-lock.json`、Dockerfile、ESLint設定などを変更した場合は、再ビルドしてください。

```bash
docker compose up -d --build frontend
```

### Nginx設定の変更

`nginx/default.conf` を変更した場合は、設定を検証してからコンテナを再作成します。

```bash
docker compose run --rm --no-deps nginx nginx -t
docker compose up -d --force-recreate nginx
```

### Compose・環境変数の変更

`compose.yaml` や `.env` を変更した場合は、次のコマンドで設定を反映します。

```bash
docker compose up -d --build
```

`docker compose restart` だけでは、Composeの環境変数やポート設定の変更は反映されません。

## ビルド・テスト

### バックエンドのチェック（ローカルGradle）

バックエンドのテスト環境にはTestcontainersを使用しています。

テスト実行時にMySQLおよびRedisの専用コンテナが
自動的に起動するため、開発用データベースや
環境変数に依存せずテストを実行できます。

#### 必要なもの

- JDK 25
- Docker Desktop、またはDocker Engine
- Gradle Wrapper（リポジトリに含まれています）

#### ビルドおよびテストの実行

Dockerが起動していることを確認してから実行してください。

```bash
cd backend
./gradlew clean build
```

テストのみを実行する場合：

```bash
./gradlew test
```

初回実行時には、テスト用Dockerイメージの
ダウンロードが行われます。

開発用のMySQL・Redisコンテナを
事前に起動する必要はありません。

#### テスト環境の構成

- MySQL：Testcontainersによる専用コンテナ
- Redis：Testcontainersによる専用コンテナ
- SMTP：TestcontainersによるMailpit専用コンテナ
- データベース名：`final_project_test`
- Spring Profile：`test`
- DBマイグレーション：Flyway
- 接続情報：`@ServiceConnection` による自動設定

テスト用コンテナには動的にポートが割り当てられるため、
開発用コンテナとのポート競合を回避できます。

テスト用の共通設定は以下のクラスで管理します。

`com.sisa.support.container.TestcontainersConfiguration`

#### テストレポート

テスト結果は以下のファイルから確認できます。

`backend/build/reports/tests/test/index.html`

#### 最新のテスト実行結果（Issue #134）

Commit 5のローカルGradle XML・JaCoCo XML集計。実行時HEADは `23b22d5`（新規テスト未コミット）、最終検証後のCommitは `c952550`。PR CI・本番検証とは区別します。

| 項目 | 結果 |
| --- | ---: |
| Test classes | 167 |
| Total / Passed | 3151 / 3150 |
| Failures / Errors / Skipped | 0 / 0 / 1 |
| Auth / Global Security | 2572 / 298（全成功） |
| Organization / User / Other | 133 / 7 / 141（Otherの既存Skip 1件） |
| Issue #134開始時からの増加 | +405 |
| Commit 5の新規統合テスト | 43 / 43 |

| JaCoCo | 全体 | Auth |
| --- | ---: | ---: |
| Instruction | 96.86% | 99.45% |
| Branch | 91.61% | 99.04% |
| Line | 97.22% | 99.24% |
| Complexity | 90.29% | 98.74% |
| Method | 98.07% | 99.53% |
| Class | 99.49% | 100.00% |

Skipは既存Azure実接続テストです。詳しくは [会社コンテキストAPI設計・Frontend連携ガイド](docs/auth/tenant-context-api.md) を参照してください。

#### Issue #85時点のテスト実行結果（履歴）

2026-12-14、Commit `a83e5b4` のローカルGradle XML・JaCoCo XML集計結果です。PR CIとは区別します。

| 項目 | 結果 |
| --- | ---: |
| Test classes | 98 |
| Total | 1746 |
| Executed / Passed | 1745 / 1745 |
| Failures / Errors | 0 / 0 |
| Expected skips | 1（Azure実接続テスト） |
| Unexpected skips | 0 |
| 実行済みテスト成功率 | 100.00% |
| 認証・Security・共通例外処理 | 1692 / 1692（88クラス） |
| 重点回帰テスト | 439 / 439 |
| RefreshIntegrationTest | 10 / 10 |
| RefreshControllerTest | 21 / 21 |
| Commit 5との差 | +10件 / +1クラス |

| 指標 | カバレッジ |
| --- | ---: |
| Instruction | 98.33% |
| Branch | 95.83% |
| Line | 98.12% |
| Complexity | 95.56% |
| Method | 99.46% |
| Class | 100.00% |

詳細は [Refresh Token更新API設計・実装ガイド](docs/auth/refresh-api.md) を参照してください。

#### Issue #67時点のテスト実行結果（履歴）

2026-12-14、Commit `ad20ff5` のバックエンド全体のローカルGradle XML・JaCoCo XML集計結果です。PR CIとは区別します。

| 項目 | 結果 |
| --- | ---: |
| Test classes | 87 |
| Total | 1616 |
| Passed | 1616 |
| Failures | 0 |
| Errors | 0 |
| Skipped | 0 |
| 成功率 | 100.00% |
| Issue #64との差 | +231件 / +10クラス |

| 項目 | カバー済み | 全体 | 未実行 | カバレッジ |
| --- | ---: | ---: | ---: | ---: |
| Instruction | 6653 | 6778 | 125 | 98.16% |
| Branch | 678 | 708 | 30 | 95.76% |
| Line | 1511 | 1543 | 32 | 97.93% |
| Complexity | 670 | 702 | 32 | 95.44% |
| Method | 331 | 333 | 2 | 99.40% |
| Class | 107 | 107 | 0 | 100.00% |

詳細は [Refresh Token v2設計・実装ガイド](docs/auth/refresh-token-rotation.md) を参照してください。

#### Issue #64時点のテスト実行記録（履歴）

Issue #64のJWT認証・会員情報取得API実装後のバックエンド全体のローカルGradle XML集計結果です（Commit `2b23fc5`）。PRのCI結果とは区別します。

```bash
cd backend
./gradlew spotlessCheck
./gradlew clean build jacocoTestReport
```

| 項目 | 結果 |
| --- | --- |
| Test classes | 77 |
| Total | 1385 |
| Passed | 1385 |
| Failures | 0 |
| Errors | 0 |
| Skipped | 0 |
| 成功率 | 100.00% |
| Issue #62との差 | +148 |

主な認証・回帰テスト：

| テストクラス | 成功 / 全体 |
| --- | --- |
| AuthenticatedUserTest | 24 / 24 |
| BearerTokenResolverTest | 49 / 49 |
| AuthenticatedUserServiceTest | 14 / 14 |
| JwtAuthenticationFilterTest | 17 / 17 |
| SecurityConfigTest | 47 / 47 |
| MeControllerTest | 9 / 9 |
| JwtAuthenticationIntegrationTest | 13 / 13 |
| JwtAuthenticationFailureIntegrationTest | 1 / 1 |
| SignupIntegrationTest | 7 / 7 |
| AuthControllerTest | 66 / 66 |
| LoginControllerTest | 14 / 14 |
| CsrfControllerTest | 6 / 6 |
| AuthRateLimitFilterTest | 18 / 18 |
| AuthRateLimitIntegrationTest | 30 / 30 |
| AuthRateLimitRedisFailureIntegrationTest | 1 / 1 |
| LoginIntegrationTest | 18 / 18 |

#### Issue #64時点のコードカバレッジ（履歴）

| 項目 | カバー済み | 全体 | 未実行 | カバレッジ |
| --- | --- | --- | --- | --- |
| Instruction | 5408 | 5533 | 125 | 97.74% |
| Branch | 517 | 545 | 28 | 94.86% |
| Line | 1248 | 1280 | 32 | 97.50% |
| Complexity | 544 | 574 | 30 | 94.77% |
| Method | 291 | 293 | 2 | 99.32% |
| Class | 97 | 97 | 0 | 100.00% |

認証関連パッケージの計測結果：

| パッケージ | Instruction | Branch |
| --- | --- | --- |
| com.sisa.domain.auth.dto.request | 97.33% | 100.00% |
| com.sisa.global.error | 88.81% | 63.16% |
| com.sisa.global.mail.service | 100.00% | N/A |
| com.sisa.domain.auth.token | 97.42% | 100.00% |
| com.sisa.domain.auth.ratelimit | 96.22% | 100.00% |
| com.sisa.global.common.entity | 100.00% | N/A |
| com.sisa.global.security | 99.11% | 92.22% |
| com.sisa.global.mail.config | 100.00% | N/A |
| com.sisa.domain.auth.entity | 100.00% | N/A |
| com.sisa.global.config | 100.00% | N/A |
| com.sisa.domain.auth.dto.response | 100.00% | N/A |
| com.sisa.domain.auth.config | 100.00% | 100.00% |
| com.sisa.domain.auth.repository | 99.15% | 98.92% |
| com.sisa.domain.auth.service | 99.86% | 98.47% |
| com.sisa.domain.auth.error | 97.30% | 50.00% |
| com.sisa.domain.auth.controller | 100.00% | N/A |
| com.sisa.domain.auth.jwt | 99.73% | 98.08% |
| com.sisa.domain.auth.validation | 100.00% | 100.00% |
| com.sisa.domain.auth.verification | 96.13% | 100.00% |
| com.sisa.global.mail.error | 100.00% | N/A |

JWT認証関連クラス：

| クラス | Instruction | Branch | Line |
| --- | --- | --- | --- |
| AuthenticatedUser | 100.00% | 100.00% | 100.00% |
| BearerTokenResolver | 100.00% | 96.15% | 100.00% |
| JwtAuthenticationFilter | 100.00% | 100.00% | 100.00% |
| SecurityConfig | 100.00% | N/A | 100.00% |
| PublicApiEndpoints | 100.00% | N/A | 100.00% |
| AuthenticatedUserService | 100.00% | 100.00% | 100.00% |
| AuthController | 100.00% | N/A | 100.00% |
| MeResponse | 100.00% | N/A | 100.00% |
| JwtTokenProvider | 100.00% | 100.00% | 100.00% |
| AccessTokenClaimsValidator | 99.47% | 97.73% | 100.00% |

未実行箇所および詳細は [JWT認証設計・実装ガイド](docs/auth/jwt-authentication.md) を参照してください。高いカバレッジは脆弱性が存在しないことを保証しません。

#### Issue #62時点のテスト実行記録（履歴）

2026-12-13、Issue #62のLocalログイン実装後のバックエンド全体のローカル計測結果です（Commit `a19214f`）。

```bash
cd backend
./gradlew spotlessCheck
./gradlew clean build jacocoTestReport
```

| 項目 | 結果 |
| --- | ---: |
| Total | 1237 |
| Passed | 1237 |
| Failures | 0 |
| Errors | 0 |
| Skipped | 0 |
| 成功率 | 100.00% |

テストクラス数：70。

| 対象 | クラス数 | 成功 / 全体 |
| --- | ---: | ---: |
| Localログイン | 10 | 111 / 111 |
| Rate Limiting | 9 | 229 / 229 |
| JWT Access Token | 7 | 196 / 196 |
| Refresh Token | 14 | 244 / 244 |
| 共通MVC・Security・Signup | 4 | 105 / 105 |

RefreshTokenCookieFactoryTest等は複数グループに含まれるため、グループの件数は合算しません。Localログイン統合テスト18件、会員登録・Mailpit・メール認証・ログイン連携、実Redis障害および回帰テストを含みます。
ローカルGradle XMLから集計した結果であり、PRのCI結果とは区別します。

#### テスト実行結果の推移

| 関連Issue | テスト件数 | 失敗 | 成功率 |
| --- | ---: | ---: | ---: |
| #48 メールアドレス認証・会員有効化 | 250 | 0 | 100% |
| #52 認証コード再発行・再送信 | 411 | 0 | 100% |
| #54 認証関連API Rate Limiting | 681 | 0 | 100% |
| #56 JWT Access Token発行・検証基盤 | 877 | 0 | 100.00% |
| #60 Redis Refresh Token管理基盤 | 1102 | 0 | 100.00% |
| #62 メールアドレス・パスワードによるログイン | 1237 | 0 | 100.00% |
| #64 JWT認証Filter・ログイン会員情報取得API | 1385 | 0 | 100.00% |
| #67 Refresh Token Rotation・Reuse Detection | 1616 | 0 | 100.00% |
| #85 Refresh Token更新API | 1746（1 skip） | 0 | 100.00%（実行分） |

Issue #62と#60の差は+135件、Issue #64と#62の差は+148件、Issue #67と#64の差は+231件です。上記はバックエンド全体のローカル計測値であり、各Issue単独の追加テスト数とは区別します。

#### Issue #62時点のコードカバレッジ（履歴）

JaCoCoを使用してバックエンドのコードカバレッジを計測します。

2026-12-13、Issue #62実装後の計測結果：

| 項目 | カバー済み | 全体 | 未実行 | カバレッジ |
| --- | ---: | ---: | ---: | ---: |
| Instruction Coverage | 5029 | 5154 | 125 | 97.57% |
| Branch Coverage | 466 | 493 | 27 | 94.52% |
| Line Coverage | 1151 | 1183 | 32 | 97.30% |
| Complexity Coverage | 498 | 527 | 29 | 94.50% |
| Method Coverage | 270 | 272 | 2 | 99.26% |
| Class Coverage | 91 | 91 | 0 | 100.00% |

認証関連パッケージの主な計測結果：

| パッケージ | Instruction Coverage | Branch Coverage |
| --- | ---: | ---: |
| com.sisa.domain.auth.config | 100.00% | 100.00% |
| com.sisa.domain.auth.controller | 100.00% | N/A |
| com.sisa.domain.auth.dto.request | 97.33% | 100.00% |
| com.sisa.domain.auth.dto.response | 100.00% | N/A |
| com.sisa.domain.auth.entity | 100.00% | N/A |
| com.sisa.domain.auth.error | 97.30% | 50.00% |
| com.sisa.domain.auth.jwt | 99.73% | 98.08% |
| com.sisa.domain.auth.ratelimit | 96.22% | 100.00% |
| com.sisa.domain.auth.repository | 99.15% | 98.92% |
| com.sisa.domain.auth.service | 99.85% | 98.37% |
| com.sisa.domain.auth.token | 97.42% | 100.00% |
| com.sisa.domain.auth.validation | 100.00% | 100.00% |
| com.sisa.domain.auth.verification | 96.13% | 100.00% |
| com.sisa.global.error | 88.81% | 63.16% |
| com.sisa.global.security | 98.63% | 86.96% |

Localログイン関連クラス：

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

JWT関連クラス：

| クラス | Instruction | Branch | Line |
| --- | ---: | ---: | ---: |
| JwtProperties | 100.00% | 100.00% | 100.00% |
| JwtConfig | 100.00% | 100.00% | 100.00% |
| JwtTokenProvider | 100.00% | 100.00% | 100.00% |
| IssuedAccessToken | 100.00% | N/A | 100.00% |
| VerifiedAccessToken | 100.00% | N/A | 100.00% |
| AccessTokenClaimsValidator | 99.47% | 97.73% | 100.00% |

Refresh Token関連クラス：

| クラス | Instruction | Branch | Line |
| --- | ---: | ---: | ---: |
| RefreshTokenConfig | 100.00% | N/A | 100.00% |
| RefreshTokenProperties | 100.00% | 100.00% | 100.00% |
| RefreshTokenGenerator | 100.00% | 100.00% | 100.00% |
| RefreshTokenHasher | 79.41% | 100.00% | 77.78% |
| RefreshTokenMetadata | 100.00% | 100.00% | 100.00% |
| RefreshTokenRepository | 97.72% | 97.22% | 97.14% |
| RefreshTokenService | 100.00% | 100.00% | 100.00% |
| IssuedRefreshToken | 100.00% | N/A | 100.00% |
| VerifiedRefreshToken | 100.00% | N/A | 100.00% |

Issue #60以前の計測結果は各Issueの設計ドキュメントに保持します。

HTMLレポート：`backend/build/reports/jacoco/test/html/index.html`

XMLレポート：`backend/build/reports/jacoco/test/jacocoTestReport.xml`

N/Aは計測対象の命令・分岐等がないことを示します。JaCoCoはJavaバイトコードを計測し、Redis Lua Scriptは実Redis統合テストで検証します。最低カバレッジ率によるビルド制限は未設定です。高いカバレッジは脆弱性が存在しないことを保証しません。

### フロントエンドのチェック

frontendコンテナが起動している状態で実行してください。

```bash
docker compose exec frontend npm run lint
docker compose exec frontend npm run build
```

- `lint`：ESLintによるコード検査
- `build`：フロントエンドのビルド確認

これらはバックエンドのテストを実行するコマンドではありません。

## DBデータの取り扱い

MySQLのデータは、名前付きボリューム `mysql_data` に保存します。

通常の `docker compose down` では、このボリュームは削除されません。

- `docker compose down -v` はDBデータを含むボリュームを削除するため、通常の終了操作では使用しないでください。

DB名・ユーザー・パスワードの初期化は、データがない状態での初回起動時に行われます。初期化後に `.env` のパスワードを書き換えても、既存のMySQLユーザーのパスワードは自動変更されません。

Redisのデータは名前付きボリューム `redis_data` に保存します。

AOFによる永続化を有効にしています。

`docker compose down -v` を実行すると、
MySQLおよびRedisのボリュームが削除されるため、
通常の終了操作では使用しないでください。

## 困ったとき

| 症状                                          | 確認すること                                                                                         |
| --------------------------------------------- | ---------------------------------------------------------------------------------------------------- |
| Dockerに接続できない                          | Docker Desktop、またはDocker Engineが起動しているか                                                  |
| ポートが使用中と表示される                    | `.env` の該当ポートを変更し、Composeで再作成する                                                     |
| 初回起動直後に502が返る                       | backend・frontendのログを確認し、起動完了後に再度アクセスする                                        |
| 画面は表示されるがAPI確認に失敗する           | `http://localhost:28080` からアクセスしているか                                                      |
| DB認証に失敗する                              | 初回起動時に設定した認証情報と、現在の `.env` が一致しているか                                       |
| Javaコードの変更が反映されない                | backendイメージを再ビルドしたか                                                                      |
| Javaの更新が反映されない                      | IDEのProject SDK、Gradle JVM、Docker内のJavaバージョンを確認する                                     |
| `Failed to determine a suitable driver class` | ローカルGradle実行時にDataSourceの環境変数を設定しているか。JDBCドライバーが依存関係に含まれているか |

## データベースマイグレーション

本プロジェクトではFlywayを使用して、
データベースのスキーマを管理します。

### マイグレーションファイルの配置場所

`backend/src/main/resources/db/migration/`

### マイグレーション一覧

| バージョン | ファイル名                   | 内容                         |
| ---------- | ---------------------------- | ---------------------------- |
| V1         | `V1__create_user_tables.sql` | 会員・認証関連テーブルの作成 |

今後のマイグレーションについては、
各ドメインの実装時に追加します。

バージョン番号はチーム内で事前に調整し、
重複しないように管理します。

### 運用ルール

- データベースの変更はFlywayで管理する。
- 適用済みのマイグレーションファイルは原則として変更しない。
- テーブルやカラムを変更する場合は、新しいSQLファイルを作成する。
- マイグレーションのバージョン番号が重複しないようにする。
- バージョン番号はチーム内で事前に調整する。
- Entityを変更する場合は、必要に応じてマイグレーションも追加する。
- Hibernateによるスキーマの自動変更は行わない。

### Hibernateの設定

`spring.jpa.hibernate.ddl-auto=validate`

Flywayによるマイグレーションの実行後、
HibernateがEntityとデータベーススキーマの整合性を検証します。

### 注意事項

開発環境であっても、既存データを削除する操作や
マイグレーション履歴の変更は慎重に行ってください。

## コーディング規約

本プロジェクトでは、チーム全体で統一された
コーディングスタイルを維持するため、
Google Java Styleを採用しています。

### 使用ツール

| ツール             | 用途                               |
| ------------------ | ---------------------------------- |
| Spotless           | コードフォーマットの自動修正・検証 |
| Google Java Format | Javaコードのフォーマット           |
| EditorConfig       | エディタ間の基本設定の統一         |

### 基本ルール

- Javaのインデントはスペース2つとする。
- Gradleのインデントはスペース4つとする。
- Javaの1行の長さは原則100文字以内とする。
- ファイルの文字コードはUTF-8とする。
- 改行コードはLFとする。
- ファイルの末尾には改行を入れる。

### コードフォーマットの実行

バックエンドディレクトリに移動します。

```bash
cd backend
```

コードを自動的にフォーマットする場合：

```bash
./gradlew spotlessApply
```

コードフォーマットを検証する場合：

```bash
./gradlew spotlessCheck
```

ビルドおよびテストを実行する場合：

```bash
./gradlew clean build
```

### IntelliJ IDEAの推奨設定

- EditorConfig supportを有効にする。
- google-java-formatプラグインを導入する（任意）。
- 既存ファイルのインデント自動検出を無効にする。

IDEの設定に関係なく、最終的なコードフォーマットの
判定基準はGradleのSpotlessとします。

### コミット前の確認

コミット前に以下のコマンドを実行してください。

```bash
./gradlew spotlessApply
./gradlew spotlessCheck
./gradlew clean build
```

コードフォーマットの違反やテストの失敗がある場合は、
修正してからコミットしてください。

## CI（継続的インテグレーション）

本プロジェクトでは、GitHub Actionsを利用して
コード品質の検証、ビルドおよびテストを自動化しています。

### バックエンドCI

- Java 25によるビルド
- Spotlessによるコードフォーマットチェック
- Gradleによるテスト
- TestcontainersによるMySQL・Redisの統合テスト
- テストレポートの保存
- JaCoCoカバレッジレポートの保存
- TestcontainersによるMailpitを利用したSMTP統合テスト

### フロントエンドCI

- Node.js 26による実行環境の構築
- npm ciによる依存関係のインストール
- npm auditによる脆弱性チェック
- ESLintによるコードチェック
- Viteによるビルド
- `.nvmrc`に基づくNode.js実行環境の構築

### CIの実行タイミング

- mainブランチへのPull Request作成・更新時
- mainブランチへのPush時
- GitHub Actionsからの手動実行時

## ブランチ保護ルール

mainブランチの安定性を維持するため、
GitHub Rulesetsを利用してブランチ保護ルールを設定しています。

| 項目               | 設定           |
| ------------------ | -------------- |
| mainへの直接Push   | 禁止           |
| Pull Request       | 必須           |
| レビュー承認       | 任意（現時点） |
| Backend CI         | 成功必須       |
| Frontend CI        | 成功必須       |
| 最新のmainとの同期 | 必須           |
| Force Push         | 禁止           |
| mainブランチの削除 | 禁止           |

### 開発フロー

1. Issueを作成する
2. mainブランチを最新の状態にする
3. 作業ブランチを作成する
4. 機能を実装する
5. ローカル環境でテストを実行する
6. CommitおよびPushを行う
7. Pull Requestを作成する
8. CIの成功を確認する
9. mainブランチにマージする
10. Issueをクローズする

### レビュー方針

開発初期段階では、Pull Requestのレビュー承認を
必須としていません。

ただし、チームメンバー間での自主的なコードレビューを
推奨します。

今後、チームの開発状況やGitHub Flowへの習熟度に応じて、
レビュー承認の必須化を検討します。

## 依存関係および脆弱性管理

本プロジェクトでは、Dependabotを利用して
依存関係のバージョンおよび脆弱性を管理しています。

### 管理対象

- Gradle
- npm
- GitHub Actions
- Dockerイメージ
- Docker Compose

### 更新方針

- 毎週月曜日の午前9時にバージョン更新を確認する。
- 脆弱性が検出された場合は、内容を確認して対応する。
- 通常のライブラリ更新ではメジャーバージョンの更新を除外する。
- 更新内容およびCIの実行結果を確認してからマージする。
- Pull Requestの自動マージは行わない。
- 複数の依存関係を更新した場合は、更新後のシステム全体の動作を確認する。
- Dockerイメージの更新時には、CIに加えて実際のコンテナ起動を確認する。
- データベースおよびRedisの更新時には、開発環境とTestcontainersのバージョンを可能な限り統一する。
- Node.jsの更新時には、.nvmrc、DockerfileおよびREADMEの整合性を維持する。
- フレームワークやミドルウェアの大規模な更新は、別途Issueを作成して対応する。
- 更新内容および検証結果を関連ドキュメントに記録する。

### Gradle Dependency Submission

GitHub Actionsを利用して、Gradleの依存関係情報を
GitHub Dependency Graphに送信しています。

mainブランチへの変更反映時に自動実行されます。

### セキュリティチェック

フロントエンドでは、CI実行時にnpm auditを実行します。

High以上の脆弱性が検出された場合は、
フロントエンドCIを失敗させます。

依存関係の更新後は、既存機能への影響を確認するため、
ビルドおよびテストを実行します。

## バックエンドのパッケージ構成

本プロジェクトでは、機能単位でコードを管理するため、
ドメイン単位のパッケージ構成（Package by Feature）を採用しています。

### 基本構成

```text
com.sisa
├── global
│   ├── config
│   ├── error
│   ├── security
│   ├── mail
│   └── common
└── domain
    ├── user
    ├── auth
    ├── organization
    ├── task
    ├── report
    ├── notification
    └── community
```

※ 上記は将来的なパッケージ構成であり、
各パッケージは機能の実装時に作成します。

### ドメイン内の基本構成

各ドメインでは、必要に応じて以下のパッケージを作成します。

- controller：HTTPリクエストの受付
- service：ビジネスロジック
- repository：データベースへのアクセス
- entity：JPAエンティティ
- dto：リクエスト・レスポンスデータ
- error：ドメイン固有のエラーコード

## APIレスポンス方針

正常時はHTTPステータスコードとレスポンスDTOを利用し、
エラー時はRFC 9457に準拠したProblemDetailを使用します。

| HTTPステータス            | 用途                       |
| ------------------------- | -------------------------- |
| 200 OK                    | 取得・更新成功             |
| 201 Created               | リソース作成成功           |
| 204 No Content            | 削除成功など               |
| 400 Bad Request           | リクエスト不正             |
| 401 Unauthorized          | 認証失敗                   |
| 403 Forbidden             | アクセス権限不足           |
| 404 Not Found             | リソースが存在しない       |
| 409 Conflict              | データの競合               |
| 500 Internal Server Error | サーバー内部エラー         |
| 503 Service Unavailable   | 外部サービスの利用不可など |

## 共通例外処理

`global.error`パッケージで共通例外処理を管理します。

| クラス                 | 役割                               |
| ---------------------- | ---------------------------------- |
| ErrorCode              | エラーコードの共通インターフェース |
| CommonErrorCode        | 共通エラーコード                   |
| BusinessException      | ビジネス例外                       |
| GlobalExceptionHandler | 例外の一元管理およびレスポンス生成 |

### エラーレスポンス例

Content-Type: application/problem+json

```json
{
    "type": "about:blank",
    "title": "Not Found",
    "status": 404,
    "detail": "Resource not found.",
    "instance": "/api/example",
    "code": "COMMON_RESOURCE_NOT_FOUND"
}
```

フロントエンドでは、原則としてdetailの文字列ではなく、
codeを使用してエラーの種類を判定してください。

### ドメイン固有のエラーコード

各ドメインでErrorCodeインターフェースを実装した
Enumクラスを作成してください。

```java
@Getter
@RequiredArgsConstructor
public enum TaskErrorCode implements ErrorCode {

  TASK_NOT_FOUND(
      HttpStatus.NOT_FOUND,
      "TASK_NOT_FOUND",
      "Task not found.");

  private final HttpStatus status;
  private final String code;
  private final String message;
}
```

Serviceなどでビジネス例外を発生させる場合は、
BusinessExceptionを使用してください。

```java
throw new BusinessException(TaskErrorCode.TASK_NOT_FOUND);
```

GlobalExceptionHandlerが例外を処理し、
統一されたエラーレスポンスを返却します。

### エラーコードの命名規則

| ドメイン     | プレフィックス |
| ------------ | -------------- |
| 共通         | COMMON\_       |
| 会員         | USER\_         |
| 認証         | AUTH\_         |
| 組織         | ORGANIZATION\_ |
| 業務指示     | TASK\_         |
| 業務報告     | REPORT\_       |
| 通知         | NOTIFICATION\_ |
| コミュニティ | COMMUNITY\_    |
| メール送信   | MAIL\_         |

### セキュリティ方針

- スタックトレースをクライアントに公開しない。
- 内部例外メッセージをそのまま返却しない。
- パスワードやトークンなどの機密情報を返却しない。
- バリデーションエラーに入力値そのものを含めない。

### テスト

共通例外処理はMockMvcを利用して検証します。

```bash
cd backend
./gradlew test --tests "com.sisa.global.error.GlobalExceptionHandlerTest"
```

このテストはMySQL、RedisおよびDockerの起動を必要としません。

## 認証・認可基盤

本プロジェクトでは、Spring Securityを利用して
認証・認可基盤を構築しています。

### 基本方針

- Spring Securityによるアクセス制御を行う。
- JWT Access Tokenによるステートレス認証を行う（Issue #64）。
- デフォルトのフォームログインを無効にする。
- HTTP Basic認証を無効にする。
- デフォルトの認証ユーザー生成を無効にする。
- CSRF対策を有効にする。
- 公開対象以外のAPIには認証を要求し、保護対象APIではACCOUNT / TENANT Scopeを検証する（Issue #116）。

### パッケージ構成

```text
global/security/
├── SecurityConfig.java
├── SecurityErrorCode.java
├── SecurityErrorResponseWriter.java
├── CustomAuthenticationEntryPoint.java
├── CustomAccessDeniedHandler.java
├── AuthenticatedUser.java
├── AuthScope.java
├── TenantContext.java
├── BearerTokenResolver.java
├── PublicApiEndpoints.java
└── JwtAuthenticationFilter.java
```

| クラス                         | 役割                           |
| ------------------------------ | ------------------------------ |
| SecurityConfig                 | 認証・認可に関する共通設定     |
| SecurityErrorCode              | セキュリティ関連のエラーコード |
| SecurityErrorResponseWriter    | エラーレスポンスの生成         |
| CustomAuthenticationEntryPoint | 認証エラーの処理               |
| CustomAccessDeniedHandler      | アクセス拒否エラーの処理       |
| AuthenticatedUser | 会員情報と検証済みTenantContextを保持する不変Principal |
| AuthScope / TenantContext | ACCOUNT / TENANTと会社IDの整合性 |
| BearerTokenResolver | Authorization Header解析 |
| PublicApiEndpoints | 公開APIのMethod・Path管理 |
| JwtAuthenticationFilter | JWT検証・会員状態確認・SecurityContext設定 |

### APIアクセス制御

| Method | Endpoint                             | 認証 | CSRF                     |
| ------ | ------------------------------------ | ---- | ------------------------ |
| GET    | `/actuator/health`                   | 不要 | 不要                     |
| GET    | `/api/auth/csrf`                     | 不要 | 不要                     |
| POST   | `/api/auth/signup`                   | 不要 | 必要                     |
| POST   | `/api/auth/verify-email`             | 不要 | 必要                     |
| POST   | `/api/auth/resend-verification-code` | 不要 | 必要                     |
| POST   | `/api/auth/login` | 不要 | 必要 |
| POST | `/api/auth/refresh` | Access Token不要（Refresh Cookie必須） | 必要 |
| POST | `/api/auth/google/challenge` | 不要 | 必要 |
| POST | `/api/auth/google/login` | 不要（Challenge Cookie必須） | 必要 |
| POST | `/api/auth/logout` | Access Token不要（Refresh Cookie任意） | 必要 |
| GET | `/api/auth/me` | 必要 | 不要 |
| その他 | その他の保護対象API | 必要（下記Scope表参照） | HTTPメソッドに応じて必要 |

公開APIはHTTPメソッドおよびパスを個別に指定します。
会員登録、メール認証、再発行、ログイン、Refresh、Logout APIはAccess Tokenによる認証なしでアクセスできますが、
POSTでは有効なCSRFトークンが必要です。
permitAllはCSRF検証を無効化しません。公開APIはJWT Filterの対象外です。保護APIではAuthorization HeaderのBearer Tokenを検証します。

#### Scope別APIアクセス制御（Issue #116）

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

詳細：[Tenant Context認証基盤・連携ガイド](docs/auth/tenant-context-authentication.md)。

### 認証・認可エラー

既存の共通例外処理と同様に、
RFC 9457に準拠したエラーレスポンスを返却します。

| HTTPステータス   | エラーコード           |
| ---------------- | ---------------------- |
| 401 Unauthorized | SECURITY_UNAUTHORIZED  |
| 403 Forbidden    | SECURITY_ACCESS_DENIED |
| 401 Unauthorized | AUTH_ACCESS_TOKEN_INVALID |
| 500 Internal Server Error | AUTH_ACCESS_TOKEN_VALIDATION_FAILED |
| 500 Internal Server Error | COMMON_INTERNAL_SERVER_ERROR |

レスポンス例：

```json
{
    "type": "about:blank",
    "title": "Unauthorized",
    "status": 401,
    "detail": "Authentication is required.",
    "instance": "/api/auth/me",
    "code": "SECURITY_UNAUTHORIZED"
}
```

### パスワード管理

パスワードのハッシュ化には
DelegatingPasswordEncoderを使用します。

現時点ではBCryptを使用し、
パスワードを平文で保存しない方針とします。

- encode()：パスワードのハッシュ化
- matches()：入力値とハッシュ値の照合

### CSRF対策

CookieCsrfTokenRepositoryを利用し、
CSRF対策を有効にしています。

POST、PUT、PATCH、DELETEなどのリクエストでは、
有効なCSRFトークンが必要となります。

クライアントは以下の手順でリクエストを送信します。

1. GET /api/auth/csrf を呼び出す。
2. レスポンスのCookieを保持する。
3. JSONレスポンスからtokenを取得する。
4. X-XSRF-TOKENヘッダーにtokenを設定する。
5. Cookieとともに対象APIへリクエストを送信する。

CSRF CookieのHttpOnly属性は有効とします。

JavaScriptからCookieを直接読み取る必要はありません。

Spring Securityのトークン処理により、
Cookieの値とレスポンス内のtokenが
異なる場合があります。

詳細については認証API設計書を参照してください。

### セキュリティテスト

MockMvcおよびSpring Security Testを利用して、
認証・認可基盤の動作を検証します。

認証済みユーザーを想定したテストでは、
@WithMockUserを使用できます。

```java
@Test
@WithMockUser
void allowsAuthenticatedRequest() throws Exception {
  mockMvc
      .perform(get("/test/security/protected"))
      .andExpect(status().isOk());
}
```

CSRFトークンが必要なリクエストでは、
csrf()を利用してテストを実行します。

```java
mockMvc
    .perform(
        post("/test/security/protected")
            .with(csrf().asHeader()))
    .andExpect(status().isOk());
```

セキュリティテストのみを実行する場合：

```bash
cd backend
./gradlew test --tests "com.sisa.global.security.SecurityConfigTest"
```

このテストはMySQL、RedisおよびDockerの起動を必要としません。

### 今後の実装予定

Issue #62でLocalログインとIP・メール単位の試行制限を実装済みです。

- 未認証アカウントの安全な復旧および再登録
- アカウント列挙への追加対策
- GoogleログインのFrontend連携・実Googleアカウント検証
- Googleアカウント手動連携
- テナントおよび店舗単位の権限管理

## 会員・認証の永続化基盤

会員情報と認証方式固有の情報を分離し、
複数の認証方式に対応可能なデータベース構成を採用しています。

### テーブル構成

| テーブル名        | 役割                                     |
| ----------------- | ---------------------------------------- |
| users             | 会員の共通情報および会員状態の管理       |
| local_credentials | メールアドレス・パスワード認証情報の管理 |
| oauth_accounts    | 外部認証サービスとの連携情報の管理       |

### 設計方針

- 会員情報と認証情報を分離する。
- 会員は共通のuser_idで識別する。
- メールアドレスを正規化して管理する。
- パスワードを平文で保存しない。
- データベース制約によって参照整合性を維持する。
- 同一メールアドレスによる自動的なアカウント統合は行わない方針とする。
- 組織および店舗への所属情報は別途管理する。

### 会員ステータス

| ステータス | 説明           |
| ---------- | -------------- |
| PENDING    | メール認証待ち |
| ACTIVE     | 利用可能       |
| SUSPENDED  | 利用停止       |

### JPAの構成

- User
- UserStatus
- UserRepository
- LocalCredential
- LocalCredentialRepository
- OAuthAccount
- OAuthProvider
- OAuthAccountRepository
- BaseTimeEntity
- JpaAuditingConfig

作成日時および更新日時はJPA Auditingによって
自動的に管理します。

日時はUTCを基準とし、
データベースにはDATETIME(6)で保存します。

### 永続化テスト

Testcontainersを利用し、
実際のMySQL環境でJPAおよびデータベース制約を検証します。

| テストクラス                  | テスト件数 |
| ----------------------------- | ---------: |
| UserRepositoryTest            |          7 |
| LocalCredentialRepositoryTest |          3 |
| OAuthAccountRepositoryTest    |          4 |
| 合計                          |         14 |

会員・認証関連のテストのみを実行する場合：

```bash
cd backend
./gradlew test --tests "com.sisa.domain.user.repository.UserRepositoryTest" --tests "com.sisa.domain.auth.repository.*"
```

テストを実行する前にDockerを起動してください。

PR #32において、Backend CIおよびFrontend CIの
成功を確認しています。

### 設計ドキュメント

詳細なテーブル定義、ER図、制約条件、
JPAマッピングおよびテスト内容については、
以下の設計書を参照してください。

- [会員・認証データベース設計書](docs/auth/database-design.md)

### 関連Issue・Pull Request

- Issue #26：会員・認証関連のデータベース設計および実装
- PR #27：会員・認証関連テーブルおよびJPA永続化基盤の実装
- PR #32：会員・認証関連の永続化テストの追加

現時点では永続化基盤の実装を完了しています。

会員・認証関連の永続化基盤に加え、
メールアドレス・パスワードによる会員登録API、
Redisによる認証コード管理および認証メール送信処理を
実装しています。

メールアドレス認証APIおよび会員ステータスの有効化はIssue #48、
認証コード再発行はIssue #52、Rate LimitingはIssue #54、
JWT Access Token発行・検証基盤はIssue #56、Redis Refresh Token内部管理基盤はIssue #60で実装済みです。
LocalログインはIssue #62、JWT認証Filterおよび会員情報取得APIはIssue #64で実装済みです。Issue #67でRefresh Tokenのv2管理・Rotation・Reuse Detection・Family失効を実装済みです。Issue #85で公開更新APIを実装済みです。Issue #92でログアウトAPI、Issue #100でGoogle ID Tokenによる登録・ログインを実装済みです。手動アカウント連携は後続課題です。

## メールアドレス・パスワードによる会員登録

メールアドレスおよびパスワードを利用した
会員登録APIを実装しています。

会員登録時にはMySQLに会員情報および認証情報を保存し、
トランザクションのコミット完了後に
Redisによるメール認証コード発行および
SMTPによる認証メール送信を行います。

### API一覧

| Method | Endpoint           | 説明                         |
| ------ | ------------------ | ---------------------------- |
| GET    | `/api/auth/csrf`   | CSRFトークンの取得           |
| POST   | `/api/auth/signup` | 会員登録および認証メール送信 |

### 実装内容

- リクエストDTOによる入力値検証
- メールアドレスおよび表示名の正規化
- メールアドレスの重複登録防止
- 並行登録時のデータベース制約違反への対応
- BCryptによるパスワードのハッシュ化
- PENDING状態の会員作成
- 会員情報と認証情報のトランザクション管理
- DBトランザクションと外部システム処理の分離
- DBコミット完了後の認証コード発行
- Redisによる認証情報の保存
- SMTPによる認証メール送信
- メール送信状態を含むAPIレスポンス
- RedisおよびSMTP障害時の例外処理
- 外部システム障害時のPENDING会員情報の維持
- RFC 9457に準拠したエラーレスポンス
- Spring SecurityおよびCSRF対策との連携

### 会員登録処理の構成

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

### トランザクション管理

SignupTransactionServiceでusersとlocal_credentialsを同一トランザクションに保存します。
会員登録のコミット完了後、InitialEmailVerificationTransactionServiceで独立した
トランザクションを開始し、対象会員の悲観的ロックを取得します。
会員IDおよびPENDING状態を確認し、ロック保持中にRedisへ初回認証情報を保存します。
関連Redis Keyが存在する場合は初回発行を拒否し、既存情報を上書きしない。
初回発行トランザクションが正常に終了した後にSMTP送信を行います。
AuthServiceにはPropagation.NEVERを設定し、既存トランザクション内からの呼び出しを禁止します。
MySQLのロールバックによってRedis更新を自動的に取り消すことはできない。

### 会員登録リクエスト

POST `/api/auth/signup`

```json
{
    "email": "user@example.com",
    "password": "TestPassword123!",
    "displayName": "テストユーザー"
}
```

事前にGET `/api/auth/csrf`を呼び出し、
取得したCSRFトークンおよびCookieを送信してください。

### 会員登録レスポンス

HTTP 201 Created

```json
{
    "userId": 42,
    "email": "user@example.com",
    "displayName": "テストユーザー",
    "status": "PENDING",
    "verificationDeliveryStatus": "SENT"
}
```

### メール送信状態

| 状態          | 説明                                                            |
| ------------- | --------------------------------------------------------------- |
| SENT          | SMTPによるメール送信処理が正常に完了した                        |
| NOT_SENT      | 初回発行拒否、Redis接続障害またはタイムアウトによりメール未送信 |
| NOT_CONFIRMED | メール送信処理に失敗し、送信結果を確認できない                  |

SENTは受信者のメールボックスへの到達を
保証するものではありません。

メール送信状態と会員ステータスは
それぞれ独立して管理します。

メール認証が完了するまで、
会員ステータスはPENDINGとなります。

### 障害発生時の処理方針

| 発生箇所                    | 処理方針                                                                |
| --------------------------- | ----------------------------------------------------------------------- |
| メールアドレス重複          | 409 Conflictを返却し、認証コード発行およびメール送信を行わない          |
| DB保存失敗                  | トランザクションをロールバックし、外部システムにアクセスしない          |
| 初回発行拒否                | 既存情報を維持し、201 CreatedとNOT_SENTを返却する                       |
| Redis接続障害・タイムアウト | PENDING会員を維持し、201 CreatedとNOT_SENTを返却する                    |
| SMTP送信障害                | PENDING会員および認証情報を維持し、201 CreatedとNOT_CONFIRMEDを返却する |
| 想定外の内部エラー          | 正常レスポンスへ変換せず、既存の例外処理へ委譲する                      |

DBコミット後に外部システム障害が発生しても、
登録済み会員の自動削除は行いません。

想定外のエラーがDBコミット後に発生した場合も、
コミット済みの会員情報は残る可能性があります。

### 開発環境での動作確認

Docker Composeを起動します。

```bash
docker compose up -d --build
```

CSRFトークンを取得した後、
会員登録APIを実行してください。

正常にメール送信処理が完了した場合は、
レスポンスのverificationDeliveryStatusが
SENTとなります。

MailpitのWeb UIから認証メールを確認できます。

http://localhost:28025

### テスト

Issue #43実装時点のテストケース数：

| テストクラス                 | 種別               | 件数 |
| ---------------------------- | ------------------ | ---: |
| SignupTransactionServiceTest | 単体テスト         |    8 |
| AuthServiceTest              | 単体テスト         |    9 |
| AuthControllerTest           | APIテスト          |   18 |
| AuthServiceIntegrationTest   | MySQL統合テスト    |   11 |
| SignupIntegrationTest        | 全体連携統合テスト |    4 |
| 合計                         |                    |   50 |

上記は会員登録処理に直接関連する5クラスの
テストケース数です。

PasswordValidatorTest、CsrfControllerTest、
SecurityConfigTestおよび既存のメール送信・
認証コード管理テストは上記集計に含みません。

最終的な実行件数および実行結果は
Gradleのテストレポートを参照してください。

全体連携統合テストではTestcontainersを利用し、
MySQL、RedisおよびMailpitを起動します。

実際に送信された認証メールとRedisのHMAC値の一致、
有効期限、重複登録、ロールバックおよび
メール送信障害時の処理を検証します。

```bash
cd backend

./gradlew test \
  --tests "com.sisa.domain.auth.service.SignupTransactionServiceTest" \
  --tests "com.sisa.domain.auth.service.AuthServiceTest" \
  --tests "com.sisa.domain.auth.service.AuthServiceIntegrationTest" \
  --tests "com.sisa.domain.auth.service.SignupIntegrationTest" \
  --tests "com.sisa.domain.auth.controller.AuthControllerTest" \
  --tests "com.sisa.global.security.CsrfControllerTest"
```

統合テストを実行する場合はDockerが必要です。

開発用Docker Composeを事前に起動する必要はありません。

### 設計ドキュメント

- [会員・認証データベース設計書](docs/auth/database-design.md)
- [会員・認証API設計書](docs/auth/api-design.md)
- [会員登録・メール認証連携設計書](docs/auth/signup-flow.md)
- [メール送信基盤 設定・利用ガイド](docs/auth/mail-setup.md)
- [メール認証コード管理基盤 設計・実装ガイド](docs/auth/email-verification.md)

### 注意事項

会員登録APIと認証メール送信の連携はIssue #43、メールアドレス認証・会員有効化はIssue #48、
認証コード再発行・再送信および間隔・回数制限はIssue #52で実装済みです。

以下は後続課題です。

- システム全体のメール送信回数制限
- 未認証アカウントの安全な所有権回復および再登録
- 第三者による先行登録への対策
- アカウント列挙および処理時間差への追加対策
- SMTP配送順序の制御および永続的な再試行機構

必要な対策が完了するまでは、開発・テスト環境での利用を前提とします。

### 関連Issue

- #26 会員・認証関連のデータベース設計および実装
- #34 メールアドレス・パスワードによる会員登録APIの実装
- #37 Spring MailおよびSMTPによるメール送信基盤の構築
- #39 Redisを利用したメール認証コード管理機能の実装
- #43 会員登録APIとメール認証コード発行・送信処理の連携

## メール送信基盤

Spring MailおよびSMTPを利用した
共通メール送信基盤を実装しています。

開発環境ではMailpitを利用し、
実際の利用者にメールを送信することなく、
メール送信処理およびメール内容を確認できます。

### 使用技術

- Spring Mail
- JavaMailSender
- Jakarta Mail
- MimeMessageHelper
- Mailpit
- Docker Compose
- Testcontainers

### パッケージ構成

```text
global/mail/
├── config/
│   ├── MailConfig.java
│   └── MailProperties.java
├── error/
│   └── MailErrorCode.java
└── service/
    └── MailService.java

domain/auth/service/
└── VerificationMailService.java
```

### クラス構成

| クラス                  | 役割                       |
| ----------------------- | -------------------------- |
| MailProperties          | メール送信元の設定管理     |
| MailConfig              | メール設定Beanの登録       |
| MailErrorCode           | メール送信関連のエラー定義 |
| MailService             | 共通メール送信処理         |
| VerificationMailService | メール認証コード通知処理   |

### 実装内容

- SMTP接続情報の環境変数化
- ConfigurationPropertiesによる設定管理
- SMTP認証およびTLS設定
- 接続・読み取り・書き込みタイムアウトの設定
- UTF-8による日本語メールへの対応
- 共通メール送信サービスの実装
- 6桁の認証コード形式の検証
- メール送信失敗時の共通例外処理
- 機密情報および認証コードのログ出力防止
- 開発環境とテスト環境の分離

### 開発環境でのメール確認

Docker Composeを利用してMailpitを起動します。

```bash
docker compose up -d mailpit
```

MailpitのWeb UIは以下のURLから確認できます。

http://localhost:28025

| 接続元                    | SMTP接続先      |
| ------------------------- | --------------- |
| Docker Compose内のBackend | mailpit:1025    |
| ホスト側からの起動        | localhost:21025 |

Mailpitのポートはローカルホストに限定しています。

### エラーコード

| HTTP Status             | Error Code       | 説明           |
| ----------------------- | ---------------- | -------------- |
| 503 Service Unavailable | MAIL_SEND_FAILED | メール送信失敗 |

MailServiceはSMTP送信処理に失敗した場合、
MAIL_SEND_FAILEDを持つBusinessExceptionを送出します。

会員登録APIではDBコミット後に発生した
MAIL_SEND_FAILEDをAuthServiceで処理し、
HTTP 201 Createdと
verificationDeliveryStatus: NOT_CONFIRMEDを返却します。

したがって、会員登録時のメール送信障害は、
通常、HTTP 503として直接返却されません。
再発行APIのSMTP障害もHTTP 200 / NOT_CONFIRMEDとして返却し、Redisの認証情報および制限情報を維持します。

### テスト

| テストクラス                | 種別           | 追加件数 |
| --------------------------- | -------------- | -------: |
| MailServiceTest             | 単体テスト     |        5 |
| VerificationMailServiceTest | 単体テスト     |       10 |
| MailServiceIntegrationTest  | SMTP統合テスト |        1 |
| 合計                        |                |       16 |

単体テストではJUnit、MockitoおよびAssertJを使用します。

SMTP統合テストではTestcontainersを利用して
独立したMailpitコンテナを起動し、
実際のメール送受信処理を検証します。

```bash
cd backend

./gradlew test \
  --tests "com.sisa.global.mail.service.*" \
  --tests "com.sisa.domain.auth.service.VerificationMailServiceTest"
```

SMTP統合テストを実行する場合はDockerを起動してください。

### 設計・設定ドキュメント

- [メール送信基盤 設定・利用ガイド](docs/auth/mail-setup.md)
- [会員・認証API設計書](docs/auth/api-design.md)
- [会員・認証データベース設計書](docs/auth/database-design.md)

### 注意事項

共通メール送信基盤とRedis認証コード管理基盤を利用します。
会員登録との連携はIssue #43、メール認証はIssue #48、再発行・再送信はIssue #52で実装済みです。
SMTPはMySQLトランザクション終了後に実行し、障害時も発行済み認証情報および再発行制限を維持します。
SMTP配送順序は保証しません。

以下は後続課題です。

- システム全体のメール送信回数制限
- 未認証アカウントの安全な所有権回復および再登録
- 第三者による先行登録への対策
- アカウント列挙および処理時間差への追加対策
- SMTP配送順序の制御および永続的な再試行機構

開発環境のMailpitを外部に公開しないでください。
本番環境のSMTPサービスは別途決定します。

### 関連Issue

- #34 メールアドレス・パスワードによる会員登録APIの実装
- #37 Spring MailおよびSMTPによるメール送信基盤の構築
- #39 Redisを利用したメール認証コード管理機能の実装
- #43 会員登録APIとメール認証コード発行・送信処理の連携

## メール認証コード管理基盤

Redisを利用したメール認証コード管理基盤を実装しています。

認証コードの生成、HMACによる保護、保存、検証、
有効期限および認証失敗回数の管理を行います。

### 使用技術

- SecureRandom
- HMAC-SHA256
- Spring Data Redis
- StringRedisTemplate
- Redis Hash
- Redis Lua Script
- JUnit
- Mockito
- AssertJ
- Testcontainers

### 認証コードの仕様

| 項目                   | 内容               |
| ---------------------- | ------------------ |
| 認証コード             | ASCII数字6桁       |
| 生成方式               | SecureRandom       |
| 保護方式               | HMAC-SHA256        |
| 保存先                 | Redis              |
| データ構造             | Redis Hash         |
| 有効期限               | 5分（300秒）       |
| 最大認証失敗回数       | 5回                |
| 同時実行制御           | Redis Lua Script   |
| 認証成功時             | 認証情報を即時削除 |
| 認証失敗時             | 失敗回数を加算     |
| 再発行時               | 既存コードの無効化 |
| 同一コードの再発行     | 拒否して再生成     |
| 再発行間隔             | 60秒               |
| 再発行制限期間         | 1時間              |
| 最大再発行回数         | 3回                |
| 制限方式               | Fixed Window       |
| 最大コード生成試行回数 | 5回                |

### パッケージ構成

```text
domain/auth/
├── config/
│   ├── EmailVerificationConfig.java
│   └── EmailVerificationProperties.java
├── error/
│   └── InitialVerificationCodeUnavailableException.java
├── verification/
│   ├── VerificationCodeGenerator.java
│   ├── VerificationCodeHasher.java
│   ├── VerificationResult.java
│   └── VerificationResendResult.java
├── repository/
│   └── EmailVerificationRepository.java
└── service/
    └── EmailVerificationService.java

resources/redis/
├── issue-verification-code.lua
├── resend-verification-code.lua
└── verify-email-code.lua
```

### 実装内容

- SecureRandomによる6桁認証コードの生成
- 認証コードの先頭ゼロの保持
- HMAC-SHA256による認証コードの保護
- ユーザーIDを含めたHMACの計算
- HMAC秘密鍵の環境変数管理
- Redis Hashによる認証情報の保存
- TTLによる認証情報の自動失効
- 認証失敗回数の管理
- 認証成功時の認証情報の削除
- 同一コードの連続再発行防止
- 再発行時の既存コードの無効化
- Lua Scriptによる原子的な発行・検証処理
- 同時リクエストによる認証コードの重複使用防止

### 認証結果

| 結果                 | 説明                           |
| -------------------- | ------------------------------ |
| SUCCESS              | 認証成功                       |
| INVALID_CODE         | 認証コード不一致               |
| EXPIRED_OR_NOT_FOUND | 有効期限切れまたは認証情報なし |
| ATTEMPTS_EXCEEDED    | 認証失敗回数の上限到達         |

### テスト

Issue #39実装時点のテストケース数：

| テストクラス                            | 種別            | テスト件数 |
| --------------------------------------- | --------------- | ---------: |
| VerificationCodeGeneratorTest           | 単体テスト      |          8 |
| VerificationCodeHasherTest              | 単体テスト      |         17 |
| EmailVerificationServiceTest            | 単体テスト      |         13 |
| EmailVerificationServiceIntegrationTest | Redis統合テスト |         12 |
| 合計                                    |                 |         50 |

Redis統合テストではTestcontainersを利用して、
実際のRedisコンテナで動作を検証します。

メール認証コード関連のテストのみを実行する場合：

```bash
cd backend

./gradlew test \
  --tests "com.sisa.domain.auth.verification.*" \
  --tests "com.sisa.domain.auth.service.EmailVerificationServiceTest" \
  --tests "com.sisa.domain.auth.service.EmailVerificationServiceIntegrationTest"
```

統合テストを実行する前にDockerを起動してください。

開発用Redisコンテナの事前起動は不要です。
上記の件数はIssue #39実装時点の記録です。
Issue #52ではRepository単体テストとRedis再発行統合テストを追加・更新しました。
現在の実行結果はGradleレポートおよびCIを参照してください。

### 設計ドキュメント

- [メール認証コード管理基盤 設計・実装ガイド](docs/auth/email-verification.md)
- [メール送信基盤 設定・利用ガイド](docs/auth/mail-setup.md)
- [会員・認証API設計書](docs/auth/api-design.md)

### 注意事項

会員登録との連携はIssue #43、会員有効化はIssue #48、再発行APIおよび間隔・回数制限はIssue #52で実装済みです。
初回発行と再発行はMySQLの悲観的ロックとRedis Lua Scriptで競合を制御します。
MySQL、RedisおよびSMTP間の完全な原子性は保証しません。

- システム全体のメール送信回数制限
- 未認証アカウントの安全な所有権回復および再登録
- 第三者による先行登録への対策
- アカウント列挙および処理時間差への追加対策
- SMTP配送順序の制御および永続的な再試行機構

開発・テスト環境に限定します。

## メールアドレス認証・会員有効化

Issue #48において、
メールアドレス認証APIおよび会員有効化機能を実装しました。

会員登録時に発行された認証コードと
登録時に設定したパスワードを検証し、
PENDING状態の会員をACTIVEへ変更します。

### API一覧

| Method | Endpoint                 | 説明                           |
| ------ | ------------------------ | ------------------------------ |
| GET    | `/api/auth/csrf`         | CSRFトークンの取得             |
| POST   | `/api/auth/signup`       | 会員登録・認証メール送信       |
| POST   | `/api/auth/verify-email` | メールアドレス認証・会員有効化 |

### 実装内容

- メールアドレス認証API
- メールアドレスの正規化
- リクエストの入力値検証
- PENDING会員の確認
- ローカル認証情報の取得
- PasswordEncoderによるパスワード照合
- Redisによる認証コード検証
- 認証コードの有効期限および失敗回数の管理
- 認証成功時のRedis認証情報削除
- PENDINGからACTIVEへの状態変更
- email_verified_atの保存
- 悲観的ロックによる同時実行制御
- Redis障害時の会員状態維持
- 共通エラーレスポンスとの連携
- Spring SecurityおよびCSRF検証との連携

### リクエスト

POST `/api/auth/verify-email`

```json
{
    "email": "user@example.com",
    "password": "TestPassword123!",
    "code": "012345"
}
```

認証コードは先頭の0を保持するため、
String型として取り扱います。

### 正常レスポンス

HTTP 200 OK

```json
{
    "userId": 1,
    "email": "user@example.com",
    "status": "ACTIVE",
    "emailVerifiedAt": "2026-12-11T11:30:00"
}
```

メール認証成功時にJWTやRefresh Tokenは発行しません。

### 処理フロー

```mermaid
flowchart TD
    A["メール認証リクエスト"] --> B["CSRF・入力値検証"]
    B --> C["AuthService"]
    C --> D["EmailVerificationTransactionService"]
    D --> E["MySQL会員取得・行ロック"]
    E --> F{"PENDING会員か"}
    F -->|No| X["認証拒否"]
    F -->|Yes| G{"パスワード一致"}
    G -->|No| X
    G -->|Yes| H["Redis認証コード検証"]
    H --> I{"認証成功"}
    I -->|No| X
    I -->|Yes| J["Redis認証情報削除済み"]
    J --> K["User.verifyEmail"]
    K --> L["MySQL Commit"]
    L --> M["200 OK / ACTIVE"]
```

### エラーコード

| HTTP | Error Code                          | 内容                                     |
| ---- | ----------------------------------- | ---------------------------------------- |
| 400  | AUTH_EMAIL_VERIFICATION_FAILED      | 会員情報、パスワードまたは会員状態が不正 |
| 400  | AUTH_VERIFICATION_CODE_INVALID      | 認証コード不一致                         |
| 400  | AUTH_VERIFICATION_CODE_EXPIRED      | 認証コード期限切れまたは未発行           |
| 429  | AUTH_VERIFICATION_ATTEMPTS_EXCEEDED | 認証失敗回数の上限到達                   |
| 503  | AUTH_VERIFICATION_UNAVAILABLE       | 認証基盤の一時的な障害                   |
| 403  | SECURITY_ACCESS_DENIED              | CSRF検証失敗                             |
| 400  | COMMON_VALIDATION_FAILED            | 入力値検証失敗                           |
| 400  | COMMON_MALFORMED_JSON               | 不正なJSON                               |
| 500  | COMMON_INTERNAL_SERVER_ERROR        | 想定外の内部エラー                       |

### トランザクションおよび同時実行制御

AuthService.verifyEmail()にはPropagation.NEVERを設定し、
既存トランザクション内での実行を禁止します。

EmailVerificationTransactionServiceにおいて
MySQLトランザクションを開始します。

UserRepositoryのfindByEmailForUpdate()を利用し、
PESSIMISTIC_WRITEによって同一会員に対する
認証処理を直列化します。

Redisの認証コード検証は、
既存のLua Scriptによって原子的に実行します。

認証成功時にはUser.verifyEmail()を呼び出し、
JPAのDirty Checkingによって
会員情報を更新します。

### MySQLとRedis間の整合性

MySQLとRedisの処理は独立しています。
Redisで認証コードを消費した後にMySQLがロールバックされた場合、PENDING状態は維持されますが、消費済みコードは復元されません。
Issue #52により、再発行条件を満たすPENDING会員は新しい認証コードを取得できます。
再発行時にRedis更新後のDB障害が発生してもRedisの更新は自動的に取り消されません。

- [メール認証コード再発行・再送信設計書](docs/auth/email-verification-resend-flow.md)

### テスト

以下のテストクラスを追加・更新しました。

| テストクラス                            | 種別                                |
| --------------------------------------- | ----------------------------------- |
| VerifyEmailRequestTest                  | 入力値検証テスト                    |
| EmailVerificationTransactionServiceTest | 単体テスト                          |
| AuthServiceTest                         | 単体テスト                          |
| AuthControllerTest                      | APIテスト                           |
| SecurityConfigTest                      | Securityテスト                      |
| EmailVerificationIntegrationTest        | MySQL・Redis統合テスト              |
| SignupIntegrationTest                   | MySQL・Redis・Mailpit全体連携テスト |

主な検証項目：

- 正常なメール認証
- 不正なパスワードおよび認証コード
- 認証コードの期限切れ
- 認証失敗回数の上限到達
- 認証コードの再利用防止
- PENDING以外の会員の認証拒否
- 同時認証リクエスト
- Redis接続障害およびタイムアウト
- MySQLコミット直前の障害によるロールバック
- 既存トランザクションからの呼び出し拒否
- CSRF検証
- 会員登録からメール受信、会員有効化までの全体連携

2026-12-11時点のバックエンド全テスト実行結果：

- Total: 250
- Passed: 250
- Failures: 0
- Errors: 0
- Skipped: 0

### 設計ドキュメント

- [メールアドレス認証・会員有効化設計書](docs/auth/email-verification-flow.md)
- [会員・認証API設計書](docs/auth/api-design.md)
- [会員登録・メール認証連携設計書](docs/auth/signup-flow.md)
- [メール認証コード管理基盤 設計・実装ガイド](docs/auth/email-verification.md)

### 制約事項

メール認証はIssue #48、再発行APIおよび再発行制限はIssue #52で実装済みです。

認証関連APIのIP単位およびメールアドレス単位の
Rate LimitingはIssue #54で実装済みです。

以下の項目は後続課題とします。

- システム全体のメール送信回数制限
- 未認証アカウントの安全な所有権回復および再登録
- 第三者による先行登録への対策
- アカウント列挙および処理時間差への追加対策
- SMTP配送順序の制御および永続的な再試行機構
- 分散IPからの大量リクエストへの追加対策
- メールアドレス単位の制限を悪用した一時的なサービス利用妨害への対策

会員レコードのロック中にパスワード照合およびRedisアクセスを行うため、
高負荷時のロック競合に注意が必要です。

SMTP送信はトランザクション外で実行します。

Rate Limitingのみですべての不正リクエストを防止できるものではありません。
必要なセキュリティ対策が完了するまでは開発・テスト環境に限定します。

Rate Limitingの詳細については、以下の設計ドキュメントを参照してください。

- [認証関連API Rate Limiting設計・実装ガイド](docs/auth/rate-limiting.md)

## メール認証コード再発行・再送信

Issue #52ではPENDING会員を対象とした認証コード再発行・再送信APIを実装しました。

### API一覧

| Method | Endpoint                             | 説明                     |
| ------ | ------------------------------------ | ------------------------ |
| POST   | `/api/auth/resend-verification-code` | 認証コード再発行・再送信 |

ログインは不要ですが、有効なCSRFトークンが必要です。

### 実装内容

- PENDING会員およびローカルパスワードの確認
- 新しい6桁のコード発行、HMAC-SHA256、旧コード無効化
- 認証失敗回数およびコードTTLの初期化
- 60秒の再発行間隔制限、Fixed Windowによる1時間以内の最大3回制限
- Redis Lua Scriptによる原子的な処理
- MySQLの悲観的ロックによる初回発行・再発行・メール認証の競合制御
- DBトランザクション外のSMTP送信
- RedisおよびSMTP障害時の例外処理

### リクエスト

```json
{
    "email": "user@example.com",
    "password": "TestPassword123!"
}
```

### 正常レスポンス

HTTP 200 OK

```json
{
    "userId": 1,
    "email": "user@example.com",
    "status": "PENDING",
    "verificationDeliveryStatus": "SENT"
}
```

SMTP送信障害時はHTTP 200 / NOT_CONFIRMEDを返却します。
Redis接続障害またはタイムアウト時はHTTP 503を返却し、メール送信を実行しません。

### Redisデータ構造

| Key                                             | 型     | TTL   |
| ----------------------------------------------- | ------ | ----- |
| `auth:email-verification:{userId}`              | Hash   | 5分   |
| `auth:email-verification:cooldown:{userId}`     | String | 60秒  |
| `auth:email-verification:resend-count:{userId}` | String | 1時間 |

初回発行は再発行回数に含めません。制限期間は最初の再発行成功から開始し、後続の再発行で延長しません。

### テスト

DTO、Controller、Security、Service、Repositoryの単体・APIテスト、
Redis Lua Script統合テスト、MySQL・Redisの同時実行テスト、Mailpitの全体連携テストを追加・更新しました。

```bash
cd backend
./gradlew spotlessCheck
./gradlew clean build jacocoTestReport
```

最新の実行件数およびカバレッジはGradleレポートとCIを参照してください。
JaCoCoはLua Scriptのカバレッジを直接計測しません。

### 設計ドキュメント

- [メール認証コード再発行・再送信設計書](docs/auth/email-verification-resend-flow.md)
- [会員・認証API設計書](docs/auth/api-design.md)
- [メール認証コード管理基盤](docs/auth/email-verification.md)

### 制約事項

認証関連APIのIP単位およびメールアドレス単位のRate LimitingはIssue #54で実装済みです。

ログインAPIの試行制限はIssue #62で実装済みです。安全な所有権回復等は後続課題です。
必要な対策が完了するまでは開発・テスト環境に限定します。

### 関連Issue

- #34 メールアドレス・パスワードによる会員登録APIの実装
- #37 Spring MailおよびSMTPによるメール送信基盤の構築
- #39 Redisを利用したメール認証コード管理機能の実装
- #43 会員登録APIとメール認証コード発行・送信処理の連携
- #48 メールアドレス認証APIおよび会員有効化機能の実装
- #52 メール認証コード再発行および再送信APIの実装

## 認証関連API Rate Limiting

Issue #54では認証関連APIへの過剰なリクエストを
抑制するため、Rate Limitingを実装しました。

### 実装内容

- IPアドレス単位のリクエスト制限
- メールアドレス単位のリクエスト制限
- APIごとに独立した制限設定
- Redis Lua Scriptによる原子的な回数管理
- Fixed Window方式
- HMAC-SHA256による識別子の保護
- 信頼できるReverse Proxyの設定
- Spring Security Filter Chainとの統合
- HTTP 429およびRetry-After
- Redis障害時のFail Closed

### 対象APIおよび制限設定

| Endpoint                                | IP単位     | メール単位  |
| --------------------------------------- | ---------- | ----------- |
| POST /api/auth/signup                   | 10回 / 1分 | 5回 / 10分  |
| POST /api/auth/verify-email             | 30回 / 1分 | 10回 / 10分 |
| POST /api/auth/resend-verification-code | 20回 / 1分 | 5回 / 10分  |
| POST /api/auth/login | 30回 / 1分 | 5回 / 5分 |
| POST /api/auth/refresh | 60回 / 1分 | 対象外 |
| POST /api/auth/google/challenge | 30回 / 1分 | 対象外 |
| POST /api/auth/google/login | 30回 / 1分 | 対象外 |
| POST /api/auth/logout | 60回 / 1分 | 対象外 |
| POST / DELETE /api/auth/tenant-context（共有） | 30回 / 1分 | 対象外 |

### 処理順序

```mermaid
flowchart TD
    A["HTTP Request"] --> B["IP Rate Limiting"]
    B --> C["CSRF検証"]
    C --> D["Bean Validation"]
    D --> E["Email Rate Limiting"]
    E --> F["AuthService / LoginService"]
```

IP単位の制限はCSRF検証より前に実行します。

メールアドレス単位の制限は
Bean Validation成功後、業務処理の前に実行します。

### エラーレスポンス

| HTTP | Error Code                   | 内容                        |
| ---- | ---------------------------- | --------------------------- |
| 429  | AUTH_RATE_LIMIT_EXCEEDED     | リクエスト制限超過          |
| 503  | AUTH_RATE_LIMIT_UNAVAILABLE  | Rate Limiting基盤の通信障害 |
| 500  | COMMON_INTERNAL_SERVER_ERROR | 想定外の内部エラー          |

Rate Limitingの429レスポンスには
Retry-Afterヘッダーを設定します。

Redis障害時は認証処理を許可しません。

実Redis障害統合テストで発生した
Connection resetについても、
Cause Chainによる例外判定を追加しています。

### 環境変数

```dotenv
AUTH_RATE_LIMIT_HMAC_SECRET=生成した秘密鍵
AUTH_RATE_LIMIT_TRUSTED_PROXIES=172.30.54.10
```

既存のメール認証用HMAC秘密鍵とは
異なる秘密鍵を設定してください。

### テスト

実Redisを利用したLua Scriptの統合テスト、
100件の同時リクエストに対する制限テスト、
API・Security統合テストおよび
実際のRedis通信障害テストを実装しました。

2026-12-12のバックエンド全体のJaCoCo計測結果：

| 項目        | カバレッジ |
| ----------- | ---------: |
| Instruction |     97.73% |
| Branch      |     93.75% |
| Line        |     97.20% |
| Method      |     98.79% |
| Class       |    100.00% |

### 制約事項

ログインAPIの試行制限はIssue #62で実装済みです。
安全な未認証アカウント復旧、
アカウント列挙対策およびシステム全体の
メール送信数制限は後続課題です。

必要なセキュリティ対策が完了するまでは、
開発・テスト環境での利用を前提とします。

### 設計ドキュメント

- [認証関連API Rate Limiting設計・実装ガイド](docs/auth/rate-limiting.md)
- [会員・認証API設計書](docs/auth/api-design.md)

### 関連Issue

- #54 認証関連APIのRate Limitingおよび不正リクエスト対策の実装

## JWT Access Token発行・検証基盤

Issue #56ではJWT Access Tokenの内部発行・検証基盤を実装し、Issue #116でACCOUNT / TENANTの認証コンテキストを追加しました。

- Spring Security OAuth2 JOSE / Nimbus JOSE + JWT、HS256、TTL 15分、Clock Skew 30秒。
- `sub` は正のLong会員IDの文字列、`jti` はUUID、`token_use` は `access`。
- `JwtTokenProvider.issueAccessToken(Long, AccessTokenContext)` と `verifyAccessToken(String)` を提供。
- `scope`、`sid`（Family ID）、TENANTのみ `tenant_id`（正のLongの正規文字列）を追加。ACCOUNTは9 Claim、TENANTは10 Claim。ACCOUNTにtenant_idが存在する場合（nullを含む）、scope・sidの欠落や不正値を拒否する。役割・店舗IDはJWTに格納しない。
- 検証時は署名・必須Claim・時刻・用途を検証し、検証結果にToken原文を保持しない。
- 不正・期限切れTokenと内部検証障害を区別する。JWT検証成功だけでは会員の存在・ACTIVE状態・権限は保証しない。
- Access TokenはMySQL・Redisへ保存しない。Refresh Token内部管理基盤はIssue #60で実装済み。LocalログインAPIはIssue #62で実装済み。JWT認証FilterはIssue #64で実装済み。Refresh Token更新APIはIssue #85で実装済み。

設定：`JWT_ACCESS_TOKEN_SECRET`（Base64、デコード後32バイト以上）。既存のHMAC秘密鍵と共用しない。

詳細：[JWT Access Token設計・実装ガイド](docs/auth/jwt-access-token.md) / [会員・認証API設計書](docs/auth/api-design.md)

関連Issue：#56

## Redis Refresh Token管理基盤

Issue #60でv1内部管理基盤、Issue #67でv2 Family管理を実装し、Issue #116で現行のv3 Family管理へ切り替えました。

- SecureRandom 32バイト、Base64 URL-safe 43文字のOpaque Token。SHA-256 Hashを利用し、原文はRedis・MySQLに保存しない。
- Redis Keyは `auth:refresh-token:v3:{tokenHash}` と `auth:refresh-family:v3:{familyId}`。Token Recordは4項目、Family Recordは8項目（scope、tenantIdを含む）。ACCOUNTのtenantIdは `-`、TENANTは正のLongの正規文字列。
- FamilyはACTIVE/REVOKED、TokenはACTIVE/USED。現在Hash・状態・期限・Redisの絶対有効期限を検証する。
- TTLはデフォルト7日、1秒〜7日の整数秒。Rotationでも初回Familyの絶対期限を延長しない。
- `issueRefreshToken`、`verifyRefreshToken`、`rotateRefreshToken`、`revokeRefreshToken` を提供する。
- Redis Luaで原子的Rotation・Reuse Detection・Family単位の失効を行う。USED TokenによるRotationで対象Familyを失効し、他のFamilyには影響しない。
- 厳格なRotation（猶予なし）を採用し、通信障害や結果不明時はFail Closed、自動再試行しない。
- v1/v2 Keyは現行ランタイムで使用せず元のTTLで自然失効させる。一括削除や新旧Backendの混在運用は行わない。旧セッションは再ログインが必要。Access Tokenの即時失効は行わない。
- 公開更新APIはIssue #85、LogoutはIssue #92、Google認証BackendはIssue #100で実装済み。Issue #116でRefresh時の認証コンテキスト維持とTENANT所属再検証を追加。Frontendの実装・実環境検証状況は別途確認する。

設定：`app.auth.refresh-token.ttl: 7d`。新規環境変数・ライブラリ・Flyway Migrationは不要です。

詳細：[Refresh Token Rotation設計・実装ガイド（現行v3・v2履歴）](docs/auth/refresh-token-rotation.md) / [旧v1設計記録](docs/auth/refresh-token.md) / [会員・認証API設計書](docs/auth/api-design.md)

関連Issue：#60、#67

## メールアドレス・パスワードによるログイン

Issue #62で `POST /api/auth/login` を実装しました。ACTIVEかつメール認証済みのLocal会員のみ認証し、JWT Access TokenをJSON、Opaque Refresh TokenをHttpOnly Cookieで返します。Local / Googleログインは共通LoginSessionIssuerでv3 ACCOUNT Family → ACCOUNT JWT（sid = Family ID）→ Cookie → 応答の順で発行します。成功JSONはaccessToken、tokenType、expiresIn、user、scope、tenantIdの6項目で、ACCOUNTではtenantId:nullを省略しません。CSRFを維持し、IP30回/1分・メール5回/5分のRate Limitingを適用します。

`AUTH_REFRESH_COOKIE_SECURE` は任意（未設定時true）。ローカルHTTPの場合のみ、既存 `.env` またはIntelliJ IDEAの実行構成に以下を追加する。

```dotenv
AUTH_REFRESH_COOKIE_SECURE=false
```

本番ではHTTPSと `true` を必須とする。既存のJWT/HMAC秘密鍵は独立して管理し、`.env`・Password・Token原文をGitやログに公開しない。

Issue #64でJWT認証Filter・SecurityContextへの登録および `GET /api/auth/me` を実装済み。Issue #67でRefresh Tokenのv2 Family管理・Rotation・Reuse Detection・Family単位の失効を内部実装した。Issue #85で公開更新API、Issue #92でログアウトAPIを実装済み。Issue #100でGoogle ID Tokenによる登録・ログインを実装済み。Issue #116でScope認可を実装済み。会社選択・切替・解除APIはIssue #134で実装済み。Googleアカウント手動連携は後続Issueとし、各業務Controllerは所属・役割を個別に検証する。

Dummy Hashと統一401は列挙・時間差への対策の一部であり、完全な防止を保証しない。安全な所有権回復、分散攻撃への対策、メール単位の制限による一時的な利用妨害、本番HTTPS・Cookie・Origin管理、ログの追加検証等は後続課題。開発・テスト環境での利用を前提とする。

詳細：[Localログイン設計・実装ガイド](docs/auth/local-login.md) / [会員・認証API設計書](docs/auth/api-design.md)

関連Issue：#62

## JWT認証Filter・ログイン会員情報取得API

Issue #64で `GET /api/auth/me` を実装しました。認証済み会員の現在の情報を返し、同一リクエストでDBを再取得しません。

```http
GET /api/auth/me
Authorization: Bearer <access-token>
```

HTTP 200、`Cache-Control: no-store`。レスポンスは `userId`、`email`、`displayName`、`status` のみです。

- JWT署名・Claims検証後、MySQLで会員の存在・ACTIVE・メール認証済みを毎回確認します。
- Controllerでは `@AuthenticationPrincipal AuthenticatedUser principal`、`principal.userId()`、会社単位の処理では `principal.requireTenantId()` を使用します。
- クライアント指定の会員ID・会社IDを認証情報として信頼しません。JWTのTenantContextをPrincipalに伝播し、現在の会社所属・店舗所属・役割・操作権限はMembershipAccessと各ドメインで検証します。
- MySQL障害時はFail Closed。Redis障害のみでは正常なJWT認証を妨げません。
- Issue #67で内部Rotation・Reuse Detection・Family失効を実装済み。公開更新APIはIssue #85、ログアウトAPIはIssue #92で実装済みです。

詳細：[JWT認証設計・実装ガイド](docs/auth/jwt-authentication.md) / [会員・認証API設計書](docs/auth/api-design.md)

関連Issue：#64

<!-- issue64-docs:v1 -->

<!-- issue67-docs:v1 -->

## Refresh Token更新API（Issue #85）

`POST /api/auth/refresh` はAccess Token不要、Refresh CookieとCSRF Cookie・Header必須、Body不要です。IP制限60回/1分（メール制限なし）を適用し、v3 Rotation・会員状態再確認・TENANTの場合の会社所属再検証の後に新しいAccess TokenをJSON、新しいRefresh TokenをHttpOnly Cookieで配送します。scope、tenantId、sidは維持し、TENANTのtenantIdはJSON文字列（例: `"101"`）です。無効な会社所属は401とし、対象Familyの失効を試みます。Familyの絶対期限は延長しません。旧Token再利用で該当Familyを失効します。Logout APIはIssue #92で実装済みです。FrontendはSingle Flight、タブ間調整、古い認証応答の破棄を考慮します。実装状況は別途確認します。

詳細：[Refresh Token更新API設計・実装ガイド](docs/auth/refresh-api.md)。

<!-- issue85-docs:v1 -->

## ログアウトAPI（Issue #92）

`POST /api/auth/logout` を実装しました。
Access TokenおよびBodyは不要ですが、有効なCSRF Cookie・Headerが必要です。

- IP Rate Limiting: 60回 / 1分。メール単位の制限なし。
- Refresh Cookieから対象Familyを特定し、Redis上で失効する。
- ACCOUNT / TENANTのACTIVE TokenおよびUSED Tokenでv3 Family失効が可能。会社所属の再検証は不要。v2 TokenのLogoutは204とCookie削除を返し、旧Keyを変更しない。
- Cookieの欠落・不正・重複・未発行・期限切れ・失効済みも正常終了とする。
- 正常時は204 No Content、Cache-Control: no-store、Max-Age=0の削除用Cookieを返す。
- Redis障害等のエラー時はCookieを削除せず、処理結果不明時の自動再試行を行わない。
- 別Family、会員情報、既発行Access Tokenの有効期限は変更しない。
- 新規環境変数、依存ライブラリ、Flyway Migrationの追加なし。

詳細：[ログアウトAPI設計・実装ガイド](docs/auth/logout-api.md)

### テスト実行結果（2026-12-15、Commit 16b5c43）

| 項目 | 結果 |
| --- | ---: |
| Total Tests | 1,849 |
| Passed | 1,848 |
| Failures / Errors | 0 / 0 |
| Expected Skips / Unexpected Skips | 1 / 0 |
| Test Classes | 107 |
| Auth / Security Tests | 1,746 / 1,746 |
| LogoutIntegrationTest | 17 / 17 |
| Executed Pass Rate | 100.00% |

Expected Skipは実Azure翻訳連携テストです。

| JaCoCo | Backend全体 | Auth / Security |
| --- | ---: | ---: |
| Instruction | 97.03% | 99.34% |
| Branch | 91.99% | 98.03% |
| Line | 96.93% | 99.09% |
| Complexity | 91.78% | 97.83% |
| Method | 99.25% | 99.69% |
| Class | 100.00% | 100.00% |

Auth / Securityの範囲は `com.sisa.domain.auth.*` と
`com.sisa.global.security.*` です。
既存のテスト結果を置き換えるものではありません。

Google認証BackendはIssue #100で実装済みです。上記はIssue #92当時の計測記録です。Frontend連携、実Googleアカウント、本番環境の検証状況は別途確認してください。

<!-- issue92-docs:v1 -->

## Google認証（Issue #100）

Google Identity Servicesから取得したID TokenをBackendで検証し、既存の会員・JWT・Refresh Token基盤を再利用する。

- `POST /api/auth/google/challenge`：NonceとHttpOnly Challenge Cookieを発行。
- `POST /api/auth/google/login`：署名・Claim・Nonceを検証し、登録またはログインを実行。
- メールアドレスによる自動アカウント統合は禁止する。
- Google専用のRS256 DecoderとアプリケーションのHS256 Access Tokenを分離する。
- IP制限は各APIで30回/1分、既存のLocalログイン等とは独立する。
- デフォルトは無効。ルート `.env` で `AUTH_GOOGLE_ENABLED=true` と `AUTH_GOOGLE_CLIENT_ID` を設定する。ComposeはGoogle設定をBackendへ渡す。
- 成功時は共通LoginSessionIssuerでv3 ACCOUNT FamilyとACCOUNT JWTを発行する。Googleアカウント手動連携は未実装。Frontend画面・実Googleアカウント・本番環境の検証状況は別途確認する。

2026-12-16、Commit 5 (`7d99608`) のローカル検証：全2,155件（2,154成功、失敗0、既存Azure実接続テスト1件Skip）、Auth + Security 2,052件成功、Google名の認証テスト255件成功。Google認証クラスのLine 99.15%、Branch 99.09%。

詳細：[Google認証設計・実装ガイド](docs/auth/google-authentication.md) / [会員・認証API設計書](docs/auth/api-design.md)。

<!-- issue100-docs:v1 -->

## Tenant Context認証基盤（Issue #116）

ACCOUNT / TENANTの認証モデル、JWT Claim、Redis v3、Principal伝播、Scope認可およびTENANT Refreshの所属再検証を実装しました。会社選択・切替・解除APIはIssue #134で実装済みです。TENANT Scopeは実際の業務権限を保証しないため、各ドメインでMembershipAccessとリソースの会社IDを検証してください。

詳細：[Tenant Context認証基盤・連携ガイド](docs/auth/tenant-context-authentication.md)。

<!-- issue116-docs:v1 -->

## 会社コンテキストAPI（Issue #134）

POST `/api/auth/tenant-context`（`{"tenantId":"101"}`）で会社選択・切替、DELETE（Bodyなし）でACCOUNTに戻ります。両方のScopeから利用可能で、Bearer JWT、Refresh Cookie、CSRFが必要です。200応答は既存RefreshResponseを使用し、更新後のAccess Token・scope・tenantIdと新Cookieを返します。

対象所属検証、sid・userId・Context照合、Redis Luaによる原子的Context更新とRotation、絶対TTL維持、Strict Reuse Detection、発行失敗時の補償失効を実装しました。同一会社の再選択・ACCOUNTからの解除もRotationします。既発行JWTの即時失効は対象外です。

会社一覧の実装PathとACCOUNT許可Pathの不一致が残っています。組織担当との連携確認が必要で、会社選択画面の完成や全業務APIの連携完了を意味しません。詳細は [会社コンテキストAPI設計・Frontend連携ガイド](docs/auth/tenant-context-api.md)。
