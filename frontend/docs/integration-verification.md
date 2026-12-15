# FE-09 Phase A 統合確認

[開発ガイド](../README.md)に戻る。以下の起動・停止・再ビルドは承認を受けた担当者用です。
現在の環境は担当者が再ビルド・起動済みです。確認だけなら再起動は不要です。

## 作業場所と起動

| 作業ツリー | 用途 |
| --- | --- |
| `sisa_final_project` | バックエンド開発・単独テスト。現在は #100 Google 認証の作業中 |
| `sisa_final_project_frontend` | フロント開発・単独テスト・独立 Vite。フロント統合中の Compose 実行場所はここだけ |

両方とも [Compose](../../compose.yaml) のプロジェクト名は `sisa_final_project` です。
コンテナ名・ポートが競合し、ネットワークと名前付きボリューム（`mysql_data`、`redis_data`）を共有します。
別ツリーからの起動は既存コンテナを置き換え、違うソース・マウント・ローカル設定を使う恐れがあります。
切り替えは担当者間で調整し、既存ボリュームと MySQL・Redis 設定の互換性を事前確認します。
秘密情報を表示・転記しないでください。**`docker compose down -v` は禁止**です。

以下はフロント統合ツリーのルートで、目的に合う行だけ実行します。PowerShell でも同じ Docker コマンドです。

```sh
# Initial setup or revision update
docker compose build backend frontend
docker compose up -d --wait
docker compose ps

# Approved backend-only update with dependencies already running
docker compose up -d --build --no-deps --wait backend

# Ordinary startup with verified images
docker compose up -d --wait

# Health via Nginx (use curl.exe in PowerShell)
curl -i http://127.0.0.1:28080/api/health

# Stop and retain named volumes
docker compose down
```

[独立 Vite の起動手順](../README.md#最初の起動)に従い、認証は http://127.0.0.1:5174 だけで確認します。
http://127.0.0.1:28025 は Mailpit です。登録・再発行前に外部転送がなくローカル宛てであることを確認します。

## 実行中の成果物を確認する

統合前に対象コミットと作業ツリーの差分を確認します。バックエンドは[このツリーのソースからビルドした JAR](../../backend/Dockerfile)を実行します。
停止・起動だけでは JAR は更新されません。タグが指す最新版ではなく、実行中のコンテナが参照するイメージ ID を使います。

```sh
git rev-parse HEAD
git status --short
docker ps --filter name=sisa_final_project-backend-1
docker inspect --format '{{.State.Status}} {{.State.Health.Status}} {{.Image}}' sisa_final_project-backend-1
```

次の `IMAGE_ID` を直前の `sha256:…` に置き換えます。

```sh
docker image inspect IMAGE_ID --format '{{.Id}} {{.Created}} {{index .Config.Labels "org.opencontainers.image.revision"}}'
```

ラベルが存在し、ビルド元を信頼できる場合のみリビジョンと照合します。作成日時やヘルスチェックだけでコミットは特定できません。
次を Python 3 の対話環境に貼り付けます（Windows は `py -3`）。コンテナ名が異なる場合は対象を確認して変更します。
JAR をメモリに読み込み、クラス内の文字列の有無だけを表示します。

```python
import io
import subprocess
import zipfile

container = "sisa_final_project-backend-1"
jar = subprocess.check_output(["docker", "exec", container, "cat", "/app/app.jar"])
with zipfile.ZipFile(io.BytesIO(jar)) as archive:
    data = archive.read("BOOT-INF/classes/com/sisa/global/security/PublicApiEndpoints.class")
    for name in ("refresh", "logout"):
        print(name, ("/api/auth/" + name).encode() in data)
```

両方 `True` が期待値です。文字列の存在だけでは全ソースの一致、マッチャーの有効性、実行結果は保証できません。
将来はビルド時に信頼できるコミット情報を付与することを別途検討します。

## 2026年12月15日の確認記録

### 障害1 — 古いバックエンドイメージ

担当者の観測では CSRF GET、Login POST、Me GET がすべて 200、制御記録は `login / ready / revision 2`。
再読み込み後は CSRF GET が 200、Refresh POST が 401 `SECURITY_UNAUTHORIZED` となり、
`uncertain` に移行して通常の認証が停止しました。ブラウザーには `refresh_token` と `XSRF-TOKEN` が存在しました。

当時のイメージは約30時間前に作成されていました。チェックアウトしたソースに存在する Refresh と Logout が
稼働 JAR の `PublicApiEndpoints.class` では両方 `False` でした。直接原因はセキュリティ契約と実行成果物の不一致です。
旧イメージの正確な Git リビジョンは不明です。

担当者は既存環境を停止して DB・Redis ボリュームを保持し、フロント統合ツリーで両イメージを再ビルドしました。
同ツリーの設定で起動し、ヘルスと新 JAR の両パスを確認後、別のブラウザーテストセッションで復元に成功しました。

A-6 での読み取り確認でも Nginx 経由で `UP`、バックエンドは `healthy`、両パスは `True` でした。
イメージ ID の先頭は `59186d0b123a`、作成日時は `2026-12-15T09:18:28Z`、リビジョンラベルは未設定です。

### 障害2 — 認証オリジンの不一致

「認証が許可されていないアドレスです。指定のサービスアドレスからアクセスしてください。」は
フロント側の制限です。担当者が指定アドレスでの正常動作を確認しました。障害1の HTTP 401 とは別件です。

オリジンはスキーム・ホスト・ポートの組です。`localhost` と `127.0.0.1`、HTTP と HTTPS、異なるポートは別オリジンです。
ホスト限定 Cookie は別ホストには送られませんが、同じホストの別ポートには属性次第で送られます。
localStorage・Web Locks・BroadcastChannel は別オリジンと協調できません。同じ Cookie で同時に更新すると、
[猶予なしの Rotation](../../docs/auth/refresh-token-rotation.md) が再利用を検知し、新しいトークンを含む Family が失効し得ます。
別ポート・Nginx・Docker 画面での認証や、現在の URL を自動的に許可する変更は禁止です。

### 担当者が実施した Chrome 確認

ローカルで接続、明示ログイン、Me とアカウント表示、再読み込み、新規タブ、2タブのほぼ同時の再読み込み、
タブ間の認証維持、同じブラウザーセッション内でタブを閉じて再度開く操作を確認しました。
Refresh Cookie と制御記録の確認、保護ルート、日韓切り替え、レスポンシブ表示も担当者から成功報告がありました。
Codex によるブラウザー再実行はありません。全競合、Cookie 到着順、Redis 内部遷移の証明にはなりません。

独立テストは Node.js で実行します。Fetch スタブ・模擬時計・模擬 Web Locks とストレージ、
React のサーバーレンダリングを使います。同時 GET 100件の 401 に対する CSRF・Refresh・Me 各1件と
再送100件はスタブでの結果です。実ブラウザーの通信回数ではありません。

## 症状別の切り分け

ログは承認された環境で必要部分のみ確認し、Cookie・トークン・個人情報をログ、画像、HAR に残しません。

| 症状 | 確認と対処 |
| --- | --- |
| ヘルス異常 | `docker compose ps`、`docker compose logs --tail 50 backend` をローカルで確認。設定の整合性、依存サービス、[Nginx](../../nginx/default.conf) の転送先と `/actuator/health` を確認 |
| Refresh 401 `SECURITY_UNAUTHORIZED` | [公開契約](../../docs/auth/refresh-api.md)と実行 JAR を照合。古いイメージを疑い、Bearer の追加や制限の緩和はしない |
| Refresh 401 `AUTH_REFRESH_TOKEN_INVALID` | Cookie の有無と送信、期限、Family 失効・再利用検知を確認。`blocked` なら原因確認後に明示ログイン |
| 403 | CSRF 発行、Cookie の送信、JSON とヘッダーの対応、サーバーの権限判定を確認 |
| 429 | `Retry-After` を尊重し、自動再試行しない |
| 500 / 503 | バックエンドと Redis を確認。既知の拒否と Rotation の成否不明を区別し、制御状態に従う |
| アドレスエラー | アドレスバーの `http://127.0.0.1:5174` と起動モードを確認 |
| `uncertain` | 自動認証・再ログインを停止。状態、revision、HTTP ステータス、エラーコードを保全し担当者へ。記録を削除しない |

開発時の再現には隔離した新しいブラウザーセッションを使えます。元の Family の失効や安全な復旧にはなりません。

## 残る手動確認と公開条件

以下は未実施です。操作は承認された専用アカウントで行い、障害試験は別途承認された隔離環境に限定します。

- [ ] **実時間の自動更新** — ログインした1タブを表示し、制御記録の revision を控えます。再読み込みせず、
  既定900秒なら失効の約30秒前に Network で CSRF GET → Refresh POST → Me GET の成功を確認します。
  認証が続き、revision が進んで `ready` に戻ることを確認します。実際の残存時間は応答に依存します。
- [ ] タブを非表示にして期限を越え、再表示時に古い情報を表示せず更新・再確認されるか確認します。
- [ ] 別ページへ移動し履歴で戻ります。`pageshow.persisted` が真の場合に BFCache 復帰後の再照合を確認します。
- [ ] 開発時の HMR で所有者を再生成し、旧処理の終了前に新しい更新が重複せず、古い応答で状態が戻らないか確認します。
- [ ] 2タブで更新を重ね、各応答の Cookie 適用と次の送信の順序を値を保存せず確認します。
- [ ] 専用環境で期限切れ・拒否・バックエンド障害を個別に再現し、HTTP コードと制御状態を照合します。
  バックエンド担当者と Redis 上の旧トークン使用済み、絶対期限の維持、再利用時の Family 失効を確認します。
- [ ] 実ブラウザーで更新送信後に通信を遮断し、自動再送せず不明時に停止することを確認します。
  `uncertain` の運用復旧は旧 Family の処置と再開条件を定め、承認後に検証します。
- [ ] **業務 API 実装後に延期** — 安全な GET の 401 と再送上限、変更時の CSRF・Bearer、失敗後の再送なしと
  実処理結果を確認します。現在の版には対象の業務契約がありません。
- [ ] 現行版で README の登録・再発行・メール認証も再確認します。FE-03 の実績は今回の再実施に含めません。

Phase A のレビューと公開判断は別です。PR 作成、CI 成功、マージは未完了です。
本番と Preview はログイン・登録を含め無効です。公開には下記 Phase B、上記実機検証、安全な不明状態の復旧手順、
配備先ごとの正規 HTTPS オリジン、Cookie 属性とリバースプロキシの検証が必要です。

## Phase B への引き継ぎ

1. **B-1** — [Logout API](../../docs/auth/logout-api.md)（CSRF 必須、成功時 204）とローカル終了を既存 Owner に統合します。
   新規保護要求を止め、対象 generation を無効化し、認証情報とキャッシュを消去します。
2. **B-2** — UI とタブ間通知を追加し、古い応答による再認証と再送を防ぎます。
3. **B-3** — 同じ Web Lock で進行中の Refresh、Login、Logout の順序を管理し、厳格な Rotation と結果不明時の停止を維持します。
4. **B-4** — 全体回帰、Cookie 削除とサーバー側 Family 失効を個別に確認します。
   ローカル終了だけでは Family 失効を証明できず、発行済み JWT の即時失効や送信済み変更の取り消しも保証できません。
