# 本番環境の配備・運用ガイド

## 1. 目的

Tsunagu-WorkをAWS EC2上に配備し、
HTTPS経由で利用できる本番環境を構築する。

初回配備は手動で実施する。
CI/CDによる自動配備は後続の改善対象とする。

本書は配備・運用手順を定義するものであり、
AWS上での実行結果は別途記録する。

関連Issue: #175

## 2. 本番環境構成

| 項目 | 構成 |
| --- | --- |
| Cloud | AWS |
| Region | ap-northeast-2 |
| Compute | Amazon EC2 |
| OS | Ubuntu 24.04 LTS |
| Container Runtime | Docker Engine |
| Orchestration | Docker Compose |
| Public Address | Elastic IP |
| Reverse Proxy | Nginx |
| Frontend | React / Vite Static Build |
| Backend | Spring Boot |
| Database | MySQL |
| Cache / Session | Redis |
| TLS | Let's Encrypt IP Certificate |
| Mail | Gmail SMTP |
| Translation | Azure Translator |

EC2のインスタンスタイプおよびディスク容量は、
配備時の負荷・費用を考慮して決定する。

## 3. ネットワーク構成

```text
Internet
    |
Elastic IP
    |
Security Group
    |
Nginx :80 / :443
    |
    +-- Frontend Static Files
    |
    +-- Backend :8080
           |
           +-- MySQL :3306
           +-- Redis :6379
           +-- Report Storage Volume
```

MySQL、RedisおよびBackendのポートは
ホスト側に公開しない。

外部通信の入口はNginxに集約する。

## 4. EC2 Security Group

| Protocol | Port | Source |
| --- | --- | --- |
| SSH | 22 | 管理者のIPアドレス /32 |
| HTTP | 80 | 0.0.0.0/0 |
| HTTPS | 443 | 0.0.0.0/0 |

HTTPはHTTPSへのリダイレクトおよび
ACME HTTP-01 Challengeに使用する。

SSHを全世界に公開しない。

MySQL、Redis、BackendおよびVite開発サーバーの
ポートは外部に公開しない。

## 5. サーバー初期設定

1. EC2インスタンスを作成する。
2. Elastic IPを割り当てる。
3. SSH鍵を使用して接続する。
4. OSのセキュリティ更新を適用する。
5. Docker EngineおよびCompose Pluginを導入する。
6. Git、OpenSSL、Python 3を利用可能にする。
7. Certbot 5.4以上を導入する。
8. 作業ディレクトリにリポジトリを取得する。

Dockerの導入は公式ドキュメントに従う。

https://docs.docker.com/engine/install/ubuntu/

Docker操作権限はroot相当の権限を持つため、
信頼できる管理者のみに付与する。

## 6. HTTPS証明書の初回発行

独自ドメインを使用しない場合は、
Elastic IPを対象としたTLS証明書を使用する。

Let's EncryptのIPアドレス証明書は
有効期間160時間の短期証明書である。

CertbotのWebroot方式を利用する。

参考:

https://letsencrypt.org/2026/03/11/shorter-certs-certbot/

### 6.1 ACME用ディレクトリの作成

```bash
sudo install -d -m 0755 /var/www/tsunagu-acme
sudo install -d -m 0700 /etc/tsunagu/tls
```

### 6.2 初回発行用HTTPサーバーの起動

本番Nginxが起動していない初回配備時のみ実施する。

```bash
docker run -d \
  --name tsunagu-acme-bootstrap \
  -p 80:80 \
  -v /var/www/tsunagu-acme:/usr/share/nginx/html:ro \
  nginx:1.31.0-alpine
```

ポート80への外部アクセスを確認する。

### 6.3 証明書の発行

PUBLIC_IPには実際のElastic IPを指定する。
CERTBOT_EMAILには管理者のメールアドレスを指定する。

```bash
sudo certbot certonly \
  --preferred-profile shortlived \
  --webroot \
  --webroot-path /var/www/tsunagu-acme \
  --ip-address "$PUBLIC_IP" \
  --cert-name tsunagu-ip \
  --email "$CERTBOT_EMAIL" \
  --agree-tos \
  --non-interactive
```

発行後、証明書と秘密鍵を本番用ディレクトリに配置する。

```bash
sudo install -m 0644 \
  /etc/letsencrypt/live/tsunagu-ip/fullchain.pem \
  /etc/tsunagu/tls/fullchain.pem

sudo install -m 0600 \
  /etc/letsencrypt/live/tsunagu-ip/privkey.pem \
  /etc/tsunagu/tls/privkey.pem

docker stop tsunagu-acme-bootstrap
docker rm tsunagu-acme-bootstrap
```

秘密鍵をGitリポジトリに保存しない。

## 7. 本番環境変数

deploy/production.env.exampleを使用する。

```bash
umask 077

if [ ! -e .env.production ]; then
  install -m 0600 \
    deploy/production.env.example \
    .env.production
fi

git check-ignore .env.production
```

以下の値は環境ごとに設定する。

- MySQL接続情報
- Redisパスワード
- 認証用HMAC Secret
- JWT署名用Secret
- Gmail SMTP認証情報
- Azure Translator接続情報
- 公開HTTPS Origin
- TLS証明書の保存先
- ACME Challengeの保存先

MySQLおよびRedisのパスワードは個別に生成する。

認証用Secretはそれぞれ独立した32バイト以上の
ランダム値をBase64形式で設定する。

開発環境のSecretを再利用しない。

### 公開環境の設定例

```dotenv
AUTH_PUBLIC_ORIGIN=https://203.0.113.10
PROD_BIND_ADDRESS=0.0.0.0
PROD_HTTP_PORT=80
PROD_HTTPS_PORT=443
PROD_TLS_DIR=/etc/tsunagu/tls
PROD_ACME_DIR=/var/www/tsunagu-acme
```

203.0.113.10は説明用IPアドレスであり、
実際には割り当てたElastic IPを使用する。

Originの末尾にスラッシュを付与しない。

IPアドレスのみの公開環境ではGoogle認証を無効とする。
ローカル環境でのGoogle認証機能は維持する。

## 8. 初回配備

本番環境では以下のComposeコマンドを使用する。

```bash
prod() {
  docker compose \
    -p tsunagu-production \
    --env-file .env.production \
    -f compose.production.yaml "$@"
}
```

環境変数が設定済みであることを確認する。

```bash
prod config --quiet
git rev-parse HEAD
```

使用するコミットIDを配備記録に保存する。

```bash
prod up -d --build --wait --wait-timeout 300

prod ps

prod exec -T nginx nginx -t
```

公開HTTPS経由で状態を確認する。

```bash
curl -fsS "https://$PUBLIC_IP/api/health"
```

証明書検証を無効化するcurl -kは
本番環境の正常性確認に使用しない。

## 9. TLS証明書の自動更新

Certbotの自動更新機能を使用する。

証明書更新後にファイルを再配置し、
Nginxの設定検証およびReloadを実行する。

```bash
sudo install -d -m 0755 \
  /etc/letsencrypt/renewal-hooks/deploy

sudo tee \
  /etc/letsencrypt/renewal-hooks/deploy/tsunagu-nginx.sh \
  > /dev/null <<'HOOK'
#!/bin/sh
set -eu

[ "$RENEWED_LINEAGE" = "/etc/letsencrypt/live/tsunagu-ip" ] \
  || exit 0

install -m 0644 \
  "$RENEWED_LINEAGE/fullchain.pem" \
  /etc/tsunagu/tls/fullchain.pem

install -m 0600 \
  "$RENEWED_LINEAGE/privkey.pem" \
  /etc/tsunagu/tls/privkey.pem

docker exec tsunagu-production-nginx-1 nginx -t
docker exec tsunagu-production-nginx-1 nginx -s reload
HOOK

sudo chmod 0755 \
  /etc/letsencrypt/renewal-hooks/deploy/tsunagu-nginx.sh
```

自動更新タイマーの稼働を確認する。

```bash
systemctl list-timers --all | grep certbot
```

更新試験およびDeploy Hookの実行を確認する。

```bash
sudo certbot renew \
  --cert-name tsunagu-ip \
  --dry-run \
  --run-deploy-hooks
```

証明書の期限を確認する。

```bash
sudo openssl x509 \
  -in /etc/tsunagu/tls/fullchain.pem \
  -noout -dates
```

更新失敗およびReload失敗は
CertbotとNginxのログから確認する。

## 10. 運用コマンド

### 状態確認

```bash
prod ps
prod logs --tail=100 backend
prod logs --tail=100 nginx
```

### サービス再起動

```bash
prod restart backend
```

### サービス停止

```bash
prod stop
```

### サービス再開

```bash
prod up -d --wait --wait-timeout 300
```

運用時にdocker compose down -vや
docker volume pruneを安易に実行しない。

永続データを格納するVolumeが
削除される可能性があるためである。

## 11. バックアップ

バックアップ対象は以下とする。

- MySQLの業務データ
- 報告添付ファイル
- 本番環境変数およびSecretの安全な別途保管
- 配備時のGitコミットID

MySQLと報告添付ファイルの整合性を確保するため、
初期運用ではメンテナンス停止中に取得する。

```bash
(
  set -eu
  umask 077

  backup_dir="$HOME/tsunagu-backups/$(date -u +%Y%m%dT%H%M%SZ)"

  mkdir -p "$backup_dir"

  trap 'prod up -d --wait --wait-timeout 300 backend nginx' EXIT

  prod stop nginx backend

  prod exec -T mysql sh -c '
    MYSQL_PWD="$MYSQL_PASSWORD" mysqldump \
      --single-transaction \
      --no-tablespaces \
      -u "$MYSQL_USER" \
      "$MYSQL_DATABASE"
  ' > "$backup_dir/mysql.sql"

  prod run --rm --no-deps -T \
    --entrypoint tar backend \
    -C /app/report-storage -czf - . \
    > "$backup_dir/report-storage.tar.gz"

  git rev-parse HEAD > "$backup_dir/commit.txt"

  test -s "$backup_dir/mysql.sql"
  tar -tzf "$backup_dir/report-storage.tar.gz" > /dev/null

  cd "$backup_dir"

  sha256sum \
    mysql.sql \
    report-storage.tar.gz \
    commit.txt \
    > SHA256SUMS
)
```

バックアップ取得後はサービスの正常性を確認する。

バックアップはアクセス制限された
別のストレージにも保管する。

RedisのVolumeは通常運用時の再起動で維持する。

障害復旧時は古い認証セッションを復元せず、
必要に応じて再ログインを要求する方針とする。

復元試験は本番データに影響しない
独立した環境で実施する。

バックアップおよび復元手順は
実機検証後に正式な運用手順として確定する。

## 12. 更新配備およびロールバック

### 更新配備前

1. CIの成功を確認する。
2. 依存関係のセキュリティ警告を確認する。
3. 現在のコミットIDを保存する。
4. MySQLと添付ファイルのバックアップを取得する。
5. Flyway Migrationの変更内容を確認する。

### 更新配備

メンテナンス時間中に最新mainを取得し、
BackendとNginxを停止した状態で配備する。

```bash
git fetch origin
git switch main
git pull --ff-only origin main

prod build backend nginx

prod stop nginx backend

prod up -d --wait --wait-timeout 300
```

配備後にHealth Checkおよび主要機能を確認する。

### ロールバック方針

アプリケーションの配備に失敗した場合は、
直前の正常なコミットを確認する。

データベースの互換性を確認した上で、
以前のアプリケーションへ戻すことを検討する。

Flyway Migration適用後は、
アプリケーションのみを以前のバージョンに戻しても
正常動作するとは限らない。

データベースとの互換性を確認できない場合は、
安易なダウングレードを実施しない。

原則として前方修正を優先し、
バックアップからの復元は影響範囲を確認して実施する。

## 13. 本番環境検証チェックリスト

- [ ] EC2の起動
- [ ] Elastic IPの割り当て
- [ ] SSHアクセス制限
- [ ] 不要なポートの非公開
- [ ] DockerおよびComposeの導入
- [ ] 公開CAによるTLS証明書の発行
- [ ] HTTPS通信
- [ ] HTTPからHTTPSへのリダイレクト
- [ ] TLS証明書の自動更新試験
- [ ] Nginx設定検証
- [ ] 全4サービスのHealth Check
- [ ] Flyway V1からV6までの適用
- [ ] Gmail SMTPによる実メール受信
- [ ] メールアドレス認証
- [ ] Local Login
- [ ] JWT認証
- [ ] Refresh Token Rotation
- [ ] Logout
- [ ] 会社選択および切替
- [ ] 会社・店舗・スタッフ管理
- [ ] 業務登録および割当
- [ ] 報告提出および承認
- [ ] 添付ファイルのアップロード・取得
- [ ] ダッシュボード
- [ ] 通知
- [ ] 掲示板
- [ ] Azure Translatorとの接続
- [ ] データ永続性
- [ ] バックアップ・復元試験
- [ ] ロールバック手順の確認
- [ ] 依存関係のセキュリティ確認

## 14. 今後の改善対象

- GitHub Actionsを使用した自動配備
- Container Registryの導入
- 自動バックアップ
- 外部監視およびアラート通知
- 証明書有効期限の監視
- Blue-Green Deployment
- 障害復旧手順の高度化

初回配備では構成の単純性と安定性を優先する。
CI/CDおよび無停止配備は初回配備後に検討する。
