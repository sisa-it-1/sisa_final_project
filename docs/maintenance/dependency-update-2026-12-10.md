# 依存関係更新・開発環境検証報告書

## 1. 基本情報

| 項目         | 内容                               |
| ------------ | ---------------------------------- |
| プロジェクト | Tsunagu-Work                       |
| 作業日       | 2026-12-10                         |
| 担当者       | キム・ジフン                       |
| 関連Issue    | #46                                |
| 作業ブランチ | chore/46-verify-dependency-updates |
| 作業区分     | 依存関係更新・開発環境整備         |

## 2. 作業目的

Dependabotによる依存関係およびDockerイメージの更新後、
既存のシステムが正常に動作することを確認する。

また、ローカル開発環境、Docker環境およびCI環境の
Node.jsバージョンを統一し、
Docker Composeのサービス起動順序を改善する。

## 3. バージョン更新内容

| 対象                        | 更新前        | 更新後        | 関連PR・Issue |
| --------------------------- | ------------- | ------------- | ------------- |
| Gradle Wrapper              | 9.8.2         | 9.9.3         | #18           |
| Nginx                       | 1.30.6-alpine | 1.31.0-alpine | #14           |
| ESLint                      | 10.15.0       | 10.16.0       | #17           |
| @vitejs/plugin-react        | 6.3.0         | 6.3.1         | #19           |
| eslint-plugin-react-refresh | 0.5.7         | 0.5.8         | #21           |
| Node.js                     | 24 LTS        | 26.15.0 LTS   | #46           |

## 4. 更新保留対象

| 対象        | 現在のバージョン | 更新候補      | 関連PR |
| ----------- | ---------------- | ------------- | ------ |
| Spring Boot | 4.1.3            | 4.2.0         | #20    |
| Redis       | 8.4.9-alpine     | 8.12.0-alpine | #16    |

### 4.1 Spring Boot

Spring Bootのマイナーバージョン更新に伴う
関連ライブラリおよびフレームワークの互換性を
別途確認する必要があるため、今回は更新しない。

### 4.2 Redis

メール認証コード管理機能では以下の技術を利用している。

- Redis Hash
- TTL
- Lua Script
- HMAC-SHA256
- 原子的な認証コード発行および検証
- 同時実行制御

Redisを更新する場合は、
Docker ComposeとTestcontainersのバージョンを統一し、
既存の認証コード管理機能を検証する必要がある。

今回は8.4.9-alpineを維持する。

## 5. Node.js実行環境の統一

### 5.1 更新方針

Node.jsのバージョンを26.15.0に統一する。

| 実行環境         | バージョン管理方法  |
| ---------------- | ------------------- |
| ローカル開発環境 | .nvmrc              |
| Docker環境       | frontend/Dockerfile |
| GitHub Actions   | node-version-file   |

### 5.2 .nvmrc

プロジェクトルートに.nvmrcを追加した。

```text
26.15.0
```

NVMを使用する場合は以下のコマンドで
対象バージョンをインストールおよび選択できる。

```bash
nvm install
nvm use
```

### 5.3 Frontend Dockerfile

以下のベースイメージを使用する。

```dockerfile
FROM node:26.15.0-bookworm-slim
```

既存の非rootユーザーによる実行構成を維持する。

依存関係はnpm ciを利用してインストールする。

### 5.4 GitHub Actions

Node.jsのバージョンを直接指定する方式から、
.nvmrcを参照する方式へ変更した。

```yaml
- name: Set up Node.js
  uses: actions/setup-node@v7
  with:
      node-version-file: ".nvmrc"
      cache: npm
      cache-dependency-path: frontend/package-lock.json
```

## 6. Docker Compose環境の改善

### 6.1 既存構成の課題

従来の構成では、
Backendコンテナの起動開始後にNginxが起動していた。

Spring Bootの初期化が完了していない場合、
Nginx経由のAPIアクセスで
一時的に502 Bad Gatewayが発生する可能性があった。

### 6.2 Backend Health Checkの追加

Spring Boot ActuatorのHealth Endpointを利用して、
Backendの状態を確認する。

| 項目         | 設定値                                |
| ------------ | ------------------------------------- |
| Endpoint     | http://127.0.0.1:8080/actuator/health |
| Interval     | 10秒                                  |
| Timeout      | 5秒                                   |
| Retries      | 6回                                   |
| Start Period | 60秒                                  |

HTTPリクエストにはcurlを使用する。

### 6.3 Backend Runtimeイメージの変更

Eclipse TemurinのRuntimeイメージには、
curlがインストールされていなかった。

そのため、Backend DockerfileのRuntime Stageに
以下の処理を追加した。

```dockerfile
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*
```

既存のMulti-stage Build構成を維持する。

アプリケーションは引き続き
UID/GID 10001の非rootユーザーで実行する。

### 6.4 Nginxの起動条件

Backendの起動条件を以下のように変更した。

```yaml
depends_on:
    frontend:
        condition: service_healthy
    backend:
        condition: service_healthy
```

BackendおよびFrontendの準備完了後に
Nginxを起動する構成とした。

### 6.5 サービス起動順序

```mermaid
flowchart TD
    M["MySQL"] -->|healthy| B["Backend"]
    R["Redis"] -->|healthy| B

    B -->|healthy| N["Nginx"]
    F["Frontend"] -->|healthy| N

    P["Mailpit"]
    N --> C["Client"]
```

Mailpitは独立したサービスとして起動する。

SMTP障害時にも会員登録処理を継続できるように、
MailpitをBackendの必須依存サービスには含めない。

### 6.6 データの維持

既存のMySQLおよびRedisのDocker Volumeを維持する。

コンテナの再ビルドおよび再作成に伴う
データ削除は行わない。

## 7. バックエンド検証

### 7.1 検証コマンド

```bash
cd backend

java -version
./gradlew --version

./gradlew spotlessCheck
./gradlew clean build
./gradlew build --warning-mode all
```

### 7.2 検証項目

- [ ] Java 25の動作確認
- [ ] Gradle Wrapper 9.9.3の動作確認
- [ ] Spring Boot 4.1.3の維持
- [ ] Spotless Check
- [ ] Gradle Clean Build
- [ ] 単体テスト
- [ ] APIテスト
- [ ] MySQL統合テスト
- [ ] Redis統合テスト
- [ ] SMTP統合テスト
- [ ] 会員登録全体連携統合テスト
- [ ] JaCoCoレポート生成
- [ ] Gradleの非推奨機能に関する警告の確認

テストレポート：

```text
backend/build/reports/tests/test/index.html
```

JaCoCoレポート：

```text
backend/build/reports/jacoco/test/html/index.html
```

## 8. フロントエンド検証

### 8.1 検証コマンド

```bash
cd frontend

node --version
npm --version

npm ci

npm ls eslint \
  @vitejs/plugin-react \
  eslint-plugin-react-refresh \
  --depth=0

npm audit --audit-level=high
npm run lint
npm run build
```

### 8.2 検証項目

- [ ] Node.js 26.15.0
- [ ] npm ci
- [ ] 更新後の依存関係バージョン確認
- [ ] npm audit
- [ ] ESLint
- [ ] Vite Build
- [ ] React開発サーバー起動
- [ ] ブラウザでの画面表示
- [ ] コンテナ内のNode.jsバージョン確認
- [ ] コンテナ内でのLintおよびBuild

## 9. Docker Compose検証

### 9.1 検証コマンド

プロジェクトルートで実行する。

```bash
docker compose config --quiet

docker compose pull nginx

docker compose up -d --build --wait --wait-timeout 180

docker compose ps
```

### 9.2 バージョン確認

```bash
docker compose exec backend java -version

docker compose exec frontend node --version

docker compose exec mysql mysql --version

docker compose exec redis redis-server --version

docker compose exec nginx nginx -v

docker compose exec nginx nginx -t
```

### 9.3 期待するコンテナ状態

| サービス | バージョン                  | 期待状態          |
| -------- | --------------------------- | ----------------- |
| MySQL    | 8.4.11                      | healthy           |
| Redis    | 8.4.9-alpine                | healthy           |
| Backend  | Java 25 / Spring Boot 4.1.3 | healthy           |
| Frontend | Node.js 26.15.0             | healthy           |
| Nginx    | 1.31.0-alpine               | running           |
| Mailpit  | 1.33.1                      | running / healthy |

### 9.4 Health Check

```bash
curl -i http://localhost:28081/actuator/health

curl -i http://localhost:28080/api/health

curl -I http://localhost:28080/

curl -i http://localhost:28025/readyz
```

### 9.5 検証項目

- [ ] Docker Compose設定検証
- [ ] Backend Dockerイメージのビルド
- [ ] Frontend Dockerイメージのビルド
- [ ] 全コンテナ起動
- [ ] Backend Health Check
- [ ] Nginx設定検証
- [ ] Backendへの直接接続
- [ ] Nginx経由のAPI接続
- [ ] Nginx経由のFrontend接続
- [ ] Mailpitへの接続

## 10. 既存機能の回帰テスト

Issue #43で実装した会員登録および
メール認証連携機能を対象とする。

### 10.1 検証対象

- GET /api/auth/csrf
- POST /api/auth/signup
- MySQLへの会員情報保存
- BCryptパスワードハッシュ
- Redisへの認証情報保存
- SMTPによる認証メール送信
- 重複会員登録の防止

### 10.2 期待結果

| 検証項目                   | 期待結果            |
| -------------------------- | ------------------- |
| CSRFトークン取得           | HTTP 200            |
| 会員登録                   | HTTP 201            |
| 会員ステータス             | PENDING             |
| verificationDeliveryStatus | SENT                |
| パスワード保存             | BCryptハッシュ      |
| Redis codeHash             | 64桁のHMAC          |
| Redis attempts             | 0                   |
| Redis TTL                  | 発行時から最大300秒 |
| Mailpit                    | 認証メール受信      |
| 重複会員登録               | HTTP 409            |
| 重複認証メール             | 追加送信なし        |

### 10.3 確認結果

- [ ] CSRFトークン取得
- [ ] 会員登録API
- [ ] PENDING会員の保存
- [ ] BCryptパスワードハッシュ
- [ ] Redis HMAC保存
- [ ] Redis TTL
- [ ] Mailpit認証メール受信
- [ ] verificationDeliveryStatus
- [ ] 重複会員登録の防止
- [ ] 重複認証メール送信の防止

## 11. 変更ファイル

| ファイル                                         | 変更内容                         |
| ------------------------------------------------ | -------------------------------- |
| .nvmrc                                           | Node.jsバージョンの固定          |
| frontend/Dockerfile                              | Node.js 26.15.0への更新          |
| .github/workflows/ci.yml                         | .nvmrcの参照                     |
| backend/Dockerfile                               | curlの追加                       |
| compose.yaml                                     | Health Checkおよび起動条件の改善 |
| README.md                                        | 更新履歴および開発環境の説明     |
| docs/maintenance/dependency-update-2026-12-10.md | 検証報告書                       |

## 12. 影響範囲

- ローカル開発環境
- Backendビルド環境
- Frontend実行環境
- Dockerイメージ
- Docker Compose起動条件
- GitHub Actions
- 開発環境に関するドキュメント

以下の変更は行っていない。

- Javaアプリケーションのビジネスロジック
- API仕様
- DBスキーマ
- Flyway Migration
- 環境変数の追加
- Spring Bootバージョン
- Redisバージョン

## 13. 制約事項

Health Checkおよびdepends_onによる起動条件は、
サービス起動時の準備状態を確認するためのものである。

実行中の障害に対する自動復旧や
高可用性を保証するものではない。

BackendのRuntimeイメージにcurlを追加したため、
追加パッケージの脆弱性管理も必要となる。

現在のDocker Compose構成は、
引き続きローカル開発環境での利用を前提とする。

## 14. 今後の対応

- Spring Boot更新時の互換性検証
- Redis更新時のTestcontainersバージョン統一
- Dockerイメージの定期的な脆弱性確認
- Node.jsのセキュリティパッチへの対応
- 依存関係更新後の継続的な回帰テスト
- メールアドレス認証APIの実装
- 認証コード再送信APIの実装

## 15. 関連Issue・Pull Request

- #14 Nginxバージョン更新
- #16 Redisバージョン更新（保留）
- #17 ESLintバージョン更新
- #18 Gradle Wrapperバージョン更新
- #19 Vite React Pluginバージョン更新
- #20 Spring Bootバージョン更新（保留）
- #21 ESLint React Refreshバージョン更新
- #43 会員登録APIとメール認証コード発行・送信処理の連携
- #46 依存関係更新後の動作検証および開発環境の整備
