# 本番構成のローカル統合検証記録

## 1. 検証概要

| 項目 | 内容 |
| --- | --- |
| プロジェクト | Tsunagu-Work |
| 関連Issue | #175 |
| 検証日 | 2026-12-19 ～ 2026-12-20 |
| main基準コミット | `17c5645` |
| インフラ検証コミット | `a73abab` |
| 検証環境 | macOS / Docker Desktop / Docker Compose |
| Composeプロジェクト | tsunagu-production |
| HTTPS Origin | https://localhost:29443 |
| TLS証明書 | ローカル検証専用の自己署名証明書 |

本番配備向けDockerイメージ、Compose、Nginx、HTTPS、
環境変数および永続ストレージを組み合わせ、
既存の開発環境とは独立したローカル統合検証を実施した。

本記録はAWSへの実配備完了を示すものではない。

## 2. 本番Frontendイメージ

| 確認項目 | 結果 |
| --- | --- |
| マルチステージDockerイメージのビルド | PASS |
| 正常なHTTPS Originを指定したビルド | PASS |
| HTTP Originを指定した場合のビルド拒否 | PASS |
| Origin未設定時のビルド拒否 | PASS |
| React静的ファイルの配信 | PASS |
| RuntimeイメージにNode.jsが存在しないこと | PASS |
| 既存開発用Dockerfileの維持 | PASS |

Frontendは本番ビルド済みの静的ファイルをNginxで配信し、
開発用Viteサーバーを本番構成に含めない。

## 3. Nginx・HTTPS検証

| 確認項目 | 結果 |
| --- | --- |
| Nginx設定の構文検証 | PASS |
| Nginx Health Check | PASS |
| HTTPからHTTPSへのリダイレクト | HTTP 308 |
| HTTPS接続 | HTTP 200 |
| ログイン画面への直接アクセス | HTTP 200 |
| 会員登録画面への直接アクセス | HTTP 200 |
| ダッシュボードへの直接アクセス | HTTP 200 |
| 割当業務画面への直接アクセス | HTTP 200 |
| 業務報告画面への直接アクセス | HTTP 200 |
| 許可されていないHostの拒否 | HTTP 421 |
| ACME Challenge用パスの応答 | PASS |

SPAルートのHTTP 200は静的ファイル配信および
ルーティングの確認結果であり、
各業務画面の認証・認可や機能検証結果ではない。

自己署名証明書を検証用curlに明示的に指定し、
証明書検証を無効化せずにHTTPS通信を確認した。

ACME Challenge用パスの応答確認は実CAによる
証明書発行成功を意味しない。

## 4. Compose構成・セキュリティ設定

| 確認項目 | 結果 |
| --- | --- |
| 開発環境と異なるComposeプロジェクト名 | PASS |
| MySQL・Redis・Backend・Nginxの4サービス | PASS |
| MySQLのホストポート非公開設定 | PASS |
| Redisのホストポート非公開設定 | PASS |
| Backendのホストポート非公開設定 | PASS |
| データ用内部ネットワーク | PASS |
| Nginxの固定Proxy IP | PASS |
| Backendの信頼済みProxy設定との一致 | PASS |
| Secure Cookieの有効化設定 | PASS |
| Google認証の無効化設定 | PASS |
| Nginxテンプレート変数の限定 | PASS |
| NginxのみのHTTP・HTTPSポート公開 | PASS |
| ローカル検証ポートのLoopbackバインド | PASS |

上記はCompose設定の構造および実行状態の確認結果であり、
第三者による侵入テストの結果ではない。

## 5. 環境変数・秘密情報管理

| 確認項目 | 結果 |
| --- | --- |
| MySQL Passwordの独立生成 | PASS |
| Redis Passwordの独立生成 | PASS |
| JWT SecretのBase64形式・長さ検証 | PASS |
| Email Verification HMAC Secretの形式検証 | PASS |
| Rate Limit HMAC Secretの形式検証 | PASS |
| 認証用秘密鍵の重複防止 | PASS |
| ローカル運用検証用環境変数ファイルの権限600 | PASS |
| 環境変数ファイルのGit管理対象外設定 | PASS |

実際の秘密鍵、Password、Token、Cookie、
個人情報は本記録に記載しない。

運用環境変数の例は
[production.env.example](../../deploy/production.env.example)
を参照する。

## 6. 全体コンテナ統合検証

### サービス実行状態

| サービス | 結果 |
| --- | --- |
| MySQL | Healthy |
| Redis | Healthy |
| Spring Boot Backend | Healthy |
| Nginx | Healthy |

初回起動時に4サービスのHealth Checkが成功し、
既存の開発用Compose環境も継続稼働していることを確認した。

### Flyway Migration

| Version | Migration | 結果 |
| --- | --- | --- |
| V1 | User | PASS |
| V2 | Organization | PASS |
| V3 | Task | PASS |
| V4 | Report | PASS |
| V5 | Notification | PASS |
| V6 | Community | PASS |

新規データベースへのMigration適用結果は6件すべて成功。

### API・ストレージ検証

| 確認項目 | 結果 |
| --- | --- |
| Nginx Health Check | PASS |
| HTTPS経由のBackend Health Check | UP |
| Frontend HTTPSアクセス | HTTP 200 |
| CSRF API | HTTP 200 |
| 未認証でのMe APIアクセス | HTTP 401 |
| Redis Ping | PONG |
| Redis AOF | yes |
| Backend実行ユーザー | UID 10001 |
| 報告添付ファイル保存先の書き込み権限 | PASS |
| 本番用Volumeの作成 | 3件 |
| 本番用Networkの作成 | 2件 |
| 開発環境との同時稼働 | PASS |

## 7. コンテナ再作成・永続性検証

本番構成の4コンテナをイメージの再ビルドなしで再作成し、
以下の状態を確認した。

| 確認項目 | 結果 |
| --- | --- |
| 4サービスの再起動およびHealth Check | PASS |
| MySQL Server UUIDの維持 | PASS |
| Redis検証用Key・Valueの維持 | PASS |
| 報告ストレージ検証用ファイルの維持 | PASS |
| 再作成後のHTTPS Backend Health Check | UP |
| 検証用Redis Keyの削除 | PASS |
| 検証用ストレージファイルの削除 | PASS |

MySQLの検証ではServer UUIDの維持を確認しており、
データディレクトリの継続利用を示す。

業務データ全体のバックアップ・復元試験や
障害復旧試験を完了したものではない。

## 8. 残存検証事項

- AWS EC2への実配備
- Elastic IPを使用した公開HTTPS環境の構築
- 公開CAによるIPアドレス証明書の発行・自動更新
- 本番用Gmail SMTPの実メール受信
- 本番用Azure Translatorとの実接続
- 実配備環境での会員登録・ログイン・Refresh・Logout
- 会社選択・切替および各業務機能の統合E2E
- 報告添付画像の実アップロード・取得
- MySQLおよび添付ファイルのバックアップ・復元試験
- ロールバック手順の実機確認
- 依存関係のセキュリティ警告の確認

公開IPアドレスのみを使用する配備では、
Google認証を無効とする。

Google認証のローカル統合検証は別途実施済みであり、
本番構成での無効化はGoogle認証機能の削除を意味しない。

## 9. 結論

本番向けDocker Compose構成のローカル統合起動、
HTTPS通信、Backend APIのReverse Proxy、
マイグレーションおよび永続ストレージの基本動作を確認した。

開発環境への影響を発生させずに、
独立した本番構成のローカル検証を実施できた。

AWS実配備と外部サービスの実接続確認は、
後続の配備作業として実施する。
