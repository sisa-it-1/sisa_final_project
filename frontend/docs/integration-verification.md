# FE-09 認証の統合確認

[開発ガイド](../README.md)に戻る。以下の起動・停止・再ビルドは承認を受けた担当者用です。
過去の起動記録と現在の稼働状態は別に確認します。確認だけなら再起動は不要です。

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
curl -i http://localhost:28080/api/health

# Stop and retain named volumes
docker compose down
```

Docker の認証は http://localhost:28080 で確認します（ポートを変更した場合は `NGINX_PORT` の値を使います）。
[独立 Vite](../README.md#最初の起動) は http://127.0.0.1:5174 で確認します。両方とも同一オリジンの `/api/` を使います。
http://127.0.0.1:28025 は Mailpit です。登録・再発行前に外部転送がなくローカル宛てであることを確認します。

## #186 の確認手順

構成変更後は `docker compose config --quiet` と `docker compose run --rm --no-deps nginx nginx -t` で検証します。
共有環境への反映は担当者と調整し、フロントと Nginx の起動設定を一緒に反映します。

- `http://127.0.0.1:28080/login?check=origin` と旧フロントエンドポート（既定 25173）の同じパスを開き、
  `http://localhost:28080/login?check=origin` に移動して、ログインフォームを表示することを確認します。
  `NGINX_PORT` を変更する構成でも、リダイレクトとフォームの表示を確認します。
  旧 URL の認証 API は 404 を返し、Nginx の `/api/health` は従来どおり確認できます。
- Docker で[登録・メール認証・ログイン](../README.md#ブラウザーでの確認手順)を確認します。
  同じプロファイルで独立 Vite を開き、Cookie のホストと認証状態が分離されていることを値を記録せずに確認します。
- Docker でリロード時の Refresh、同一オリジンの複数タブ、ログアウトと他タブへの反映を確認します。
  複数会社に所属する専用アカウントを使って、会社の選択・切替後と再読み込み後の会社を照合します。
- Google の実アカウントを使う場合は、公開 Client ID と[許可オリジン](../README.md#google-認証115)を確認してから
  公式ボタンでログインし、Challenge、ログイン、Me の結果を確認します。

### #186 の検証結果

基準コミット `c52f6a4` の作業差分で、隔離した Compose 環境と Chrome を使いました。
Docker は `NGINX_PORT=48080`、旧 URL は `FRONTEND_PORT=45173`、独立 Vite は既定の 5174 です。

| 確認項目 | 結果 |
| --- | --- |
| 正規 URL、旧 URL からの画面遷移、ヘルスチェック | ログインフォームの表示、パス・クエリー維持、ヘルス 200 を確認 |
| 会員登録・メール認証・ログイン | ローカル Mailpit でメールを受信し、会員登録 201、メール認証 200、ログイン・Me 200 を確認 |
| Cookie・Refresh・マルチタブ | 同じ Chrome プロファイルで Docker と独立 Vite の Cookie が別ホストに分かれ、Docker の再読み込みで Refresh に成功。Logout 204 後に Docker の別タブも終了し、独立 Vite では認証を継続 |
| 会社選択・切替 | 2 社間で切り替え、再読み込み後も選択中の会社を維持 |
| 本番用 HTTPS ビルド | ローカル TLS でログイン、Secure Cookie、Refresh、Logout を確認。配備先での検証は未実施 |
| Google 認証 | オリジン設定と既存の自動テストを確認。実 Google アカウントでの操作は未実施 |

## Google認証の実アカウント統合検証（2026年12月19日）

### 検証環境

- 対象Issue: #100、#115
- 基準コミット: `1aa181b`（main）
- 実行環境: Docker Compose / Nginx / Chrome
- 認証オリジン: `http://localhost:28080`
- Google Identity Servicesの実Googleアカウントを使用
- 開発用OAuth Web Client IDを使用
- Client ID、認証情報、Token、Cookieの実値は検証記録に含めない

### ブラウザー統合検証

| 確認項目 | 結果 |
| --- | --- |
| Google認証の有効化・画面表示 | PASS |
| Google Identity Servicesの読み込み | PASS |
| Challenge発行・公式ログインボタン表示 | PASS |
| 実Googleアカウントによる新規会員登録 | PASS |
| Google ID Token検証・アプリケーション認証 | PASS |
| 会員情報取得（Me） | PASS |
| Refresh API・再読み込み後の認証復元 | PASS |
| 会社選択・再読み込み後の会社コンテキスト維持 | PASS |
| 複数タブ間の認証状態同期 | PASS |
| Logout・他タブへの反映 | PASS |
| 同一Googleアカウントによる再ログイン | PASS |
| 再ログイン時の同一会員ID維持 | PASS |
| 既存Local会員と同一メールアドレスの場合の認証拒否 | PASS |

既存Local会員と同一のメールアドレスを使用した場合、
既存の認証方法でログインするよう案内され、
自動的なアカウント連携が発生しないことを確認した。

### データベース整合性

Google認証で新規登録した検証用会員について、
以下のデータベース状態を確認した。

| 確認項目 | 結果 |
| --- | --- |
| 会員ステータス | ACTIVE |
| メール認証済み | YES |
| Google認証情報の件数 | 1 |
| Local認証情報の件数 | 0 |

個人情報および実際の認証識別子は記録対象外とする。

### 自動テストおよび品質検証

| 項目 | 結果 |
| --- | --- |
| Backend Spotless Check | PASS |
| Backend Google認証関連テスト | 255 / 255 PASS |
| Frontend全体Node.jsテスト | 1,013 / 1,013 PASS |
| Frontend ESLint | PASS |
| Frontend Production Build | PASS |

Backendの結果はGoogle認証関連の集中テストであり、
Backend全体テストの実行結果ではない。

Frontendの初回テストでは、Dockerコンテナから継承した
`DOCKER_NGINX_PORT` と独立Vite環境を前提とする
テストの期待値が一致しなかった。

テストプロセスに限って実行環境の設定を除去し、
全1,013件の成功を確認した。
Dockerサービスの環境設定および認証実装は変更していない。

再現コマンド:

```bash
docker compose exec -T frontend sh -c '
  env -u DOCKER_NGINX_PORT \
      -u AUTH_PUBLIC_ORIGIN \
      -u VITE_GOOGLE_AUTH_ENABLED \
      -u VITE_GOOGLE_CLIENT_ID \
      node --test test/*.test.js
'
```

### 残存確認事項

- 実際の本番配備環境でのGoogle認証は未確認。
- 公開IPアドレスのみを使用する配備ではGoogle認証を無効とする方針。
- Googleアカウントの手動連携・連携解除は対象外。
- Google公式ボタンの表示領域にスクロールバーが出る軽微なUI課題を確認。
- Production Buildの既存チャンクサイズ警告は継続課題。
- 本検証による認証ソースコード、Migration、共通設定の変更はない。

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

## Phase A の確認記録（2026年12月15日）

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
当時の認証は独立 Vite に限定されていました。#186 では別ホストの Docker 用認証オリジンを追加し、
各環境の設定済みオリジンとブラウザーの厳密な照合を維持します。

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
| アドレスエラー | Docker は `http://localhost:28080`（または指定ポート）、独立 Vite は `http://127.0.0.1:5174` を確認 |
| `uncertain` | 自動認証・再ログインを停止。状態、revision、HTTP ステータス、エラーコードを保全し担当者へ。記録を削除しない |

開発時の再現には隔離した新しいブラウザーセッションを使えます。元の Family の失効や安全な復旧にはなりません。

## Phase B のログアウト確認

**B-2 の担当者報告** — デスクトップでのログアウト、再読み込み、履歴で戻る操作、明示的な再ログインを確認済みです。
追加の手動確認についても完了報告がありますが、個別の記録がない項目は確認待ちとします。
**B-3 の実ブラウザー検証は延期**しています。B-4 ではソースの照合と [Node.js の回帰テスト](../README.md#ci-とトラブルシューティング)を実施し、
実ブラウザーや稼働中のバックエンドでの再検証は行っていません。

### 手動確認チェックリスト

以下は次回の手順と期待値です。「報告あり」は上記の操作に限り、通信内容やすべての期待値の確認を意味しません。
実行中の JAR を照合し、許可された専用アカウントと対象環境の認証オリジンを使います。
複数タブは同じブラウザープロファイル・同じオリジンで開きます。日本語と韓国語で[結果別の案内](../README.md#ログアウトと画面表示)を照合します。

競合、通信障害、強制終了など結果不明やデータ消失を招く試験（特に 7〜12）は、別途承認された隔離開発環境と
使い捨てのテストセッションに限定します。共有サービスを停止したり、制御記録を編集・削除したりしないでください。
記録は環境、操作順、HTTP メソッド・パス・件数・ステータス、制御記録の kind・state・revision、画面の変化に限ります。
認証情報、Cookie 値、識別子の実値、HAR は残しません。

| # | 操作 | 期待する観測 | 確認状況 |
| --- | --- | --- | --- |
| 1 | デスクトップの `/app` でサイドバー下部からログアウト | 保護内容が消え、CSRF GET → Logout POST 各1回。空の 204 と `logout / blocked` の確定後に `/login` で成功を案内 | 操作の報告あり |
| 2 | 終了後に再読み込み、履歴で戻る、`/app` を直接開く | 以前の会員情報は再表示されず、自動 Refresh も起きない。保護ルートからは `/login` に戻る | 再読み込み・戻るは報告あり。直接アクセスは確認待ち |
| 3 | 終了後に明示ログイン | Login と Me が成功すると `/app` に移り、以前の終了通知や待ち時間が消える | 操作の報告あり |
| 4 | モバイル幅でドロワー下部からログアウト | 連打しても送信は1回。ドロワーとスクロール制限が解除され、遷移先の通知にフォーカスが移る | 確認待ち |
| 5 | 2タブで同じセッションを開き、片方でログアウト | 他方も終了を検出して保護内容を隠す。別タブでの終了を案内し、サーバー成功と断定しない。追加の Logout はない | 確認待ち |
| 6 | 一方をバックグラウンドに置き、他方でログアウト後に復帰 | 再照合で終了を検出し、古い画面や自動更新が復活しない | 延期 |
| 7 | 2タブでほぼ同時にログアウト | 同じセッションへの Logout POST は合計1回。両方で認証が終了し、後発の操作が再送されない | 延期 |
| 8 | ログアウト直前に CSRF GET だけを失敗させる | Logout POST は0回。ローカル終了と未送信を案内し、記録の保存に成功すれば `blocked` になる | 確認待ち |
| 9 | ログアウト完了後すぐ別タブでログインし、古いタブに戻る | 新しいログインを古い操作で終了させない。古いタブも以前の利用者を復元せず、新しい利用者を自動で引き継がない | 確認待ち |
| 10 | 有効期限前の Refresh POST の応答を遅らせ、待機中にログアウト | 直ちに保護内容が消える。先行応答が正常なら順に Logout へ進み、遅い応答で再認証しない。Refresh の結果不明時は Logout を送らない | 延期 |
| 11 | `logout / pending` の保存後、完了前に専用タブまたはブラウザーを強制終了し、同じプロファイルで再度開く | ロック取得後も同じ操作が `pending` なら `uncertain` になり、復元・再ログイン・再送を停止。別の操作に替わっていれば古い確認で上書きしない | 延期 |
| 12 | 隔離環境で Logout POST をサーバーが処理した後、応答がブラウザーに届かないようにする | サーバー側の処理結果を別途照合。画面は未確認を案内し、`uncertain` が再読み込み後も残る。自動再送や再ログインはない | 延期 |

### ブラウザーとバックエンドで別々に確認すること

- ブラウザーでは 204 の `Cache-Control: no-store`、削除用 Cookie の対象パスと `Max-Age=0`、実際の削除を確認します。
  競合時は Refresh・Logout・次の Login の応答順と Cookie 適用順、新しいセッションの維持も確認します。適用順は未検証です。
- バックエンド担当者と、対象 Family の失効、旧セッションからの更新拒否、別 Family への影響がないことを確認します。
  [Logout API](../../docs/auth/logout-api.md) は対象を特定できない場合も 204 を返します。ローカル終了や Cookie 削除だけでは失効を証明できません。
  発行済み JWT の即時失効や、送信済みの変更の取り消しも保証されません。

## その他の手動確認と公開条件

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

Phase A は PR #104 でマージ済みです。Phase B のレビューと公開判断は別です。

## 本番 HTTPS の統合確認

[本番ビルドの手順](../README.md#本番ビルドの認証オリジン)に従い、配備先の正規 HTTPS オリジンを
`AUTH_PUBLIC_ORIGIN` に設定します。省略したビルドでは認証は無効です。
Preview は既存のビルドを配信し、ビルド時に埋め込まれた値をそのまま使用します。

公開前に、対象オリジンで以下を確認します。

- [ ] 実ブラウザーで Local のログイン、登録・メール認証、更新、ログアウト、複数タブでの同期、会社切り替えを確認する。
  セキュアコンテキスト、Web Locks、ストレージ、および上記の不明状態からの安全な復旧も確認する。
- [ ] HTTPS での CSRF と、Refresh・Google Challenge Cookie の `Secure`、`HttpOnly`、対象パス、配送と削除を確認する。
- [ ] Google OAuth の承認済み JavaScript オリジンと、フロントエンド・バックエンドの公開 Web Client ID の一致を確認する。
  実際の GIS ボタンとポップアップを使い、Challenge の取得からログイン完了まで確認する。
- [ ] Nginx 経由で同一オリジンの `/api/`、Cookie とヘッダーの転送、SPA ルートへの直接アクセスを確認する。

Node.js の回帰テストとビルドは、設定と模擬ブラウザーでの認証制御を確認します。上記は実際の配備先で確認が必要です。
