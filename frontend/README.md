# Tsunagu-Work フロントエンド開発ガイド

Tsunagu-Work は、本社が店舗に業務を指示し、担当者が報告し、責任者が承認する流れを支援するアプリです。

- FE-01 では開発環境、共通 UI、API クライアント、QueryClient、フォームと入力検証、日本語・韓国語対応、接続確認を整備しました。
- FE-02 ではデザインシステムと共通レイアウトを整備し、画面幅に応じた表示とキーボード操作に対応しました。
- FE-03 では会員登録、メールアドレス認証、確認コードの再発行、ローカルログイン、認証状態の管理を実装しました。
- FE-09 Phase A では認証の復元・自動更新・タブ間調整と[保護 API の使い方](#保護された業務-api)を整備しました。
- FE-09 Phase B では[ログアウト](#ログアウトと画面表示)を実装し、別タブでの認証終了や更新中の競合に対応しました。

ログイン後は `/app` で自分のアカウント情報を確認できます。
会社・店舗の権限管理、業務指示、報告・承認、掲示板は今後の実装範囲です。

## 最初の起動

[統合環境の起動・実行 JAR の照合・障害記録・未実施の確認](docs/integration-verification.md)を参照し、既存の Docker 環境でバックエンドと Nginx が起動していることを確認します。
初めて共有環境を用意する場合は担当者と相談し、[リポジトリの手順](../README.md)を参照してください。

macOS / Linux ではリポジトリのルートから実行します。[.nvmrc](../.nvmrc) のバージョンが未導入なら先に `nvm install` を実行します。

```sh
nvm use
cd frontend
npm ci
npm run dev -- --host 127.0.0.1 --port 5174 --strictPort
```

Windows では Node.js 26.15.0 と npm を用意し、PowerShell で `cd frontend` から同じ手順を実行します。
以降、特記のないコマンドは `frontend/` で実行します。

[ローカルの画面](http://127.0.0.1:5174)を開き、「接続を確認する」を押します。
「正常応答」が表示されれば接続成功です。終了は起動したターミナルで Ctrl+C を押します。

| ホスト側ポート | 用途 |
| --- | --- |
| 5174 | 独立 Vite の画面・認証（`http://127.0.0.1:5174`） |
| 28080 | Nginx 経由の Docker の画面・認証・API（`http://localhost:28080`） |
| 25173 | 旧 Docker 画面 URL のリダイレクト |
| 28081 | バックエンドの直接確認用。コンテナ内は 8080 |
| 28025 | ローカルの Mailpit。認証メールの確認用 |

### FE-09 の認証を使う場合

独立 Vite では `http://127.0.0.1:5174`、Docker Compose では Nginx 経由の `http://localhost:28080` で認証します。
各環境でブラウザーのオリジンが設定の 1 件と完全に一致する必要があります。
Docker の `NGINX_PORT` を変更する場合は変更後のポートで開いてください。
Docker 側の `http://127.0.0.1:28080` や旧フロントエンドポート（既定 25173）の画面 URL は、
パスとクエリーを保って Docker の認証 URL にリダイレクトします。

Docker と独立 Vite はホスト名を分けて、ホスト限定の Cookie と認証セッションを分離します。
Web Locks と永続ストレージを利用できるブラウザーが必要です。Docker のポートを変えると同じホストの
Cookie が残り、Web Locks とストレージは新しいオリジンに分かれます。切替時は旧ポートでログアウトして
タブを閉じ、新しい URL でログインしてください。

以前の Cookie だけでは復元できないため、移行時は一度ログインしてください。
以降は画面を開くとセッションの復元を試み、有効期限に合わせて自動更新します。
実環境への接続確認は、認証操作が許可されたテスト環境・アカウントに限ってください。
処理結果が不明な場合はログインも停止します。制御記録を削除せず管理者に連絡してください。

### 本番ビルドの認証オリジン

本番で認証を有効にするには、`frontend/` で `AUTH_PUBLIC_ORIGIN` に配信先の正規 HTTPS オリジンを
1 件指定してビルドします。以下のドメインは例です。

```sh
AUTH_PUBLIC_ORIGIN=https://app.example.test npm run build
```

[Vite の設定](vite.config.js)は正規化済みの `https://ホスト[:ポート]` だけを受け付けます。
HTTP、ワイルドカード、複数オリジン、ユーザー情報、パス、クエリー、フラグメント、末尾の `/`、
明示的な既定ポート `:443` はエラーになります。変数を省略した本番ビルドは成功し、認証は無効になります。
空文字列を設定した場合はエラーになります。

Local 認証と Google 認証は、ビルドに埋め込まれた同じ `AUTH_ORIGIN` とブラウザーのオリジンが完全に一致する場合に利用できます。
セキュアコンテキスト、Web Locks、永続ストレージも必要です。Google 認証には下記の追加設定が必要です。
対象外の Vite モードと Preview の設定では認証オリジンを無効にします。
`npm run preview` はビルド済みファイルを配信するため、起動時の環境変数で埋め込み済みのオリジンを変更できません。
公開前の確認項目は [本番 HTTPS の統合確認](docs/integration-verification.md#本番-https-の統合確認)を参照してください。

### Google 認証（#115）

既定で無効です。独立 Vite で変更する場合は Git 管理外の `frontend/.env.local` に設定します。

```dotenv
VITE_GOOGLE_AUTH_ENABLED=false
VITE_GOOGLE_CLIENT_ID=
```

フラグが正確に `true` で、有効な形式の公開 Web Client ID があり、ブラウザーのオリジンが
`AUTH_ORIGIN` と完全に一致する場合だけ読み込みを許可します。
ID はバックエンドの `AUTH_GOOGLE_CLIENT_ID` と同じ値を使います。Client Secret は不要で、
フロントエンドには設定しないでください。形式の検査だけでは登録状況や認証の可否は確認できません。

Docker ではルートの `AUTH_GOOGLE_ENABLED` と公開の `AUTH_GOOGLE_CLIENT_ID` を Compose がフロントとバックエンドへ渡します。
Google Cloud の承認済み JavaScript 生成元には、ローカル検証用の `http://localhost` と
実際に開く `http://localhost:28080`（変更した場合はそのポート）を登録します。[Google Identity Services の設定](https://developers.google.com/identity/gsi/web/guides/get-google-api-clientid)

SDK は明示的な要求時だけ読み込みます。通信待ちを 10 秒に制限し、自動再試行はしません。
挿入前の失敗や自分で追加したスクリプトの通信エラー後は再要求できます。
タイムアウト後は遅れて利用可能になった API のみ再利用し、利用できなければページの再読み込みが必要です。

[Auth Owner](src/features/auth/lib/authOwner.js) の `useAuth().google` は、初期化前や認証基盤を
利用できない場合は `null` です。[試行の状態](src/features/auth/lib/googleAuthLifecycle.js) は
`subscribe` と `getSnapshot` で購読します。セッションの状態とは別に管理します。

1. ゲストが明示的に準備を選んだときだけ `prepare(signal)` で既存の SDK ローダーを呼びます。
   準備は最長 30 秒です。送信済みの通信は終了まで待ちます。
2. 同一オリジンのタブで Web Lock `tsunagu-work.google.attempt` を待ち行列に入らず取得します。
   競合時は `busy` で終了します。その内側でだけ既存の `tsunagu-work.auth` を取得し、
   CSRF 取得と Challenge 発行を行います。ログインの epoch は作りません。
3. 認証用ロックを解放し、サーバーの nonce で GIS を初期化します。`ready` になったら
   空の専用要素 `<div data-google-button>` に `renderButton(element, locale)` で公式ボタンを表示します。
   言語は `ja`（既定）または `ko` です。選択中は試行用ロックだけを保持し、通常の認証操作を妨げません。
4. 有効な試行のコールバックだけを一度受け付けます。認証用ロックを再取得し、ログイン開始前に
   世代・epoch・revision・期限を照合します。CSRF 取得後も送信直前に自分の処理と期限を再確認します。
   画面から credential を直接送信する操作はありません。

期限は CSRF 取得時間を含む `expiresAt`（有効期間 1〜300 秒）で判定し、画面復帰時にも確認します。
画面を離れるときは準備に渡した AbortSignal を中止します。明示的な `cancel()`、期限切れ、
別のログインや会員登録・メール認証、HMR でもボタンとコールバックを無効にします。
送信後は結果を確認してから試行用ロックを解放します。送信済みログインは期限経過だけでは取り消しません。

GIS の初期化は失敗を含めて文書ごとに一度です。初期化前の回復可能な失敗は終了後に再操作できます。
`reloadRequired` の場合は次の試行にページの再読み込みが必要です。自動再発行・再送・再読み込みは行いません。

ローカルログインと同じ Web Lock の中で、LoginResponse のアプリ用トークン候補を使って Me を確認します。
両方式のログインは `scope: "ACCOUNT"` と明示的な `tenantId: null` を必須とします。
Google ID Token の内容は解釈せず、保存や業務 API への転用もしません。
会社選択・切り替え、更新、ログアウトは共通の認証コーディネーターで処理します。
会社の切り替えが確定すると、以前の会社のリクエストとキャッシュを無効化します。
同じ会社でのトークン更新では、その会社のキャッシュを維持します。

送信後は認証方式ごとに HTTP ステータスとエラーコードを照合します。セッション発行前の拒否が
確認できた場合は `blocked` となり、改めてログインできます。Google では新しい Challenge と credential が必要です。
応答消失や発行結果が不明な障害では `uncertain` が再読み込み後も残り、自動更新と両方式のログインを停止します。

ロックは同じオリジンでこの手順に従うタブだけを調整します。別オリジン、旧版、通信タイムアウト後の
遅延した Set-Cookie などによる Cookie の置き換えは防ぎ切れません。最終的な nonce 照合はサーバーが行います。

ログイン画面と会員登録の初期画面では、通常のフォームの下に準備ボタンを表示します。
無効時は区切り線も含めて非表示です。入力欄を埋めずに準備を選び、続いて GIS の公式ボタンで
認証します。登録済みの場合はログインになります。メールアドレスの重複やアカウントの競合時は
従来のログイン方法を案内し、自動連携は行いません。通常のログイン・会員登録は引き続き利用でき、
登録結果・メール認証・再送画面には Google 認証を表示しません。

案内は日本語・韓国語で切り替わりますが、公式ボタンの言語はその試行の初回表示時に固定します。
キャンセル・期限切れを区別し、再読み込みが必要な場合は処理終了後に手動操作を案内します。
結果が不明な場合はログインを停止し、再読み込みを案内しません。

準備と再読み込みのクリック時にも、画面遷移、フォームの検証中かどうか、Auth Owner と
制御記録の現在の状態を確認します。会員登録の入力検証中に画面を離れた場合は送信しません。
公式ボタンを表示できなかった場合はキャンセルと区別し、元の専用要素から外れたボタンの
コールバックは受け付けません。

Google ログインの成功応答は JSON 形式と会員情報を確認してから受理します。送信後に
形式が不正な応答を受けた場合は `uncertain` とし、待機中のログアウトも送信しません。
[回帰テスト](test/googleAuthSecurity.test.js) では模擬通信・時計・ロックでこれらの境界を確認します。
実際の GIS ボタン・ポップアップ、実アカウント、Cookie の配送と複数タブでの動作は未検証です。

### API プロキシ

```text
独立 Vite: Browser → Vite dev server → /api/ proxy → Nginx → Spring Boot
Docker: Browser → Nginx → Spring Boot (/api/) / Vite (画面)
GET /api/health → http://127.0.0.1:28080/api/health → /actuator/health
```

[Vite](vite.config.js) はパスを書き換えず、`changeOrigin: false` で Host を維持します。
[ヘルスチェックのパス変換](../nginx/default.conf)は Nginx が担当します。
既定値なら環境変数は不要です。Nginx が例えば 38080 で起動している場合だけ、信頼できる接続先を指定して起動します。

macOS / Linux

```sh
DEV_API_PROXY_TARGET=http://127.0.0.1:38080 npm run dev -- --host 127.0.0.1 --port 5174 --strictPort
```

PowerShell

```powershell
$env:DEV_API_PROXY_TARGET = "http://127.0.0.1:38080"
npm run dev -- --host 127.0.0.1 --port 5174 --strictPort
```

PowerShell で既定値に戻すには停止後に `Remove-Item Env:DEV_API_PROXY_TARGET` を実行します。
`npm run preview` のプロキシは無効です。本番では配信側で同一オリジンの `/api/` と SPA のフォールバックを設定します。

### Worktree と Docker

`git worktree list` で同じリポジトリの作業場所とブランチを確認できます。
バックエンドとフロントエンドは別の Worktree・ブランチで開発し、新規作成は事前に担当者と相談します。
ブランチ名は担当 Issue に合わせます（例：`feature/70-frontend-design-system`）。

[Compose](../compose.yaml) のプロジェクト名は `sisa_final_project` です。
ポートやネットワーク、ボリュームが競合するため、別の Worktree で全サービスを二重起動しないでください。
フロント統合中は `sisa_final_project_frontend` のルートだけで Compose を操作します。
マウント元は起動した側のファイルです。独立 Vite と Docker の起動手順は上記を参照してください。

[Dockerfile](Dockerfile) は開発用です。`node:26.15.0-bookworm-slim`（Debian）を使い、
`/app` で `node` ユーザーが `npm ci` を実行し、Vite を 5173 で起動します。
Nginx は画面を `frontend:5173`、API を `backend:8080` に転送します。Docker の Vite ポートはコンテナネットワーク内で使用します。
依存関係が古い場合は担当者にイメージの再ビルドを相談し、共有サービスを無断で再起動しないでください。

## 技術構成とコードの場所

JavaScript（ES Modules）と JSX を使います。TypeScript / TSX は使いません。
以下は FE-03 時点の解決済みバージョンです。宣言範囲は [package.json](package.json)、固定版は
[package-lock.json](package-lock.json)、手元の環境は `npm ls --depth=0` で確認できます。

| 用途 | バージョン |
| --- | --- |
| 開発・ビルド | Node.js 26.15.0、npm 11.21.3（ローカル）、Vite 8.3.8、ESLint 10.16.0 |
| 描画・ルーティング | React / React DOM 19.3.1、React Router 8.5.4 |
| スタイル・部品 | Tailwind CSS / @tailwindcss/vite 4.3.5、Radix UI 1.8.4、Lucide React 1.91.0、Sonner 2.0.8 |
| クラス結合・バリエーション | cn 0.5.2、class-variance-authority 0.7.1 |
| 通信・サーバー状態 | Axios 1.21.1、TanStack Query 5.108.7 |
| フォーム・検証 | React Hook Form 7.93.0、Zod 4.6.7、@hookform/resolvers 7.0.16 |
| 多言語 | i18next 27.2.12、react-i18next 18.0.3 |

shadcn/ui は CLI 4.24.1 で生成したソースを管理します。CLI は実行時依存に含めません。
[設定](components.json)は new-york、Zinc、`tsx: false`、`rsc: false` です。

`@/` は `src/` を指します。実装例は [HomePage](src/pages/HomePage.jsx) →
[HealthCheckCard](src/features/health/components/HealthCheckCard.jsx) →
[healthApi](src/features/health/api/healthApi.js) → [共通 Axios](src/api/client.js) の順に読めます。

| src 配下 | 役割 |
| --- | --- |
| app/ | 共通プロバイダー、ルーター、認証状態に応じたルート制御 |
| api/ | 共通クライアント、エラー変換、翻訳キー |
| components/ui/ | Button（操作）、Card（表示枠）、Input、Label、Textarea（入力）、Toaster（通知） |
| components/common/ | LanguageSwitcher（言語）、FormField（入力枠）、FieldError（入力エラー）、LoadingState、ErrorState、EmptyState（画面状態） |
| components/layout/ | 公開・認証・業務ページの共通レイアウト、ナビゲーション、ページ見出し |
| features/health/ | 接続確認専用の API とコンポーネント |
| features/auth/ | 認証 API、入力検証、フォーム、トークン管理、AuthProvider、useAuth |
| pages/ | ホーム、会員登録、メール認証、ログイン、アカウント情報、404 の画面構成 |
| lib/ | スタイル結合、フォームエラーの共通関数 |
| i18n/ | 初期化と locales 配下の言語別 JSON |
| assets/ | 画像などの静的素材 |

company、task、report、community、dashboard は実装時に必要なものだけ features 配下に作ります。

## API と状態管理

共通クライアントのベース URL は `/api`、タイムアウトは 10,000 ms です。
`api.get("/health")` を使います。`api.get("/api/health")` はプレフィックスが重複して拒否されます。
既存の関数は次のように使えます。

```js
import { getHealth } from "@/features/health/api/healthApi"

export async function isHealthy(signal) {
  const { data } = await getHealth(signal)
  return data?.status === "UP"
}
```

Fetch アダプターで同一オリジンに限定し、リダイレクトを拒否します。
絶対 URL、外部 URL、親ディレクトリへの移動は禁止です。リクエスト単位でアダプターやセキュリティ設定を上書きしないでください。
フロントのパス検査に加え、バックエンドで認証・認可を必ず行います。

失敗時は [ApiError](src/api/errors.js) を受け取ります。実際の HTTP `status` を優先し、
`kind` で種類を判定します。ProblemDetail の `code`、検証対象の `fieldErrors`、
429 の Retry-After が正の整数なら `retryAfterSeconds` を利用できます。
読み取りや変更送信前の `cancelled` は通知を省けます。変更送信後は結果を確認します。401 で一律に更新・遷移せず、403 を CSRF と断定せず、
429 も自動再送しません。変更の再試行は結果確認後に利用者が判断します。
[キー変換](src/api/errorMessages.js)の例は `getApiErrorKey({ code: "AUTH_LOGIN_FAILED" })` → `errors.auth.loginFailed` です。
サーバーの detail や例外全体を画面に出さないでください。

サーバーデータは [TanStack Query](src/app/providers/queryClient.js)、画面内の状態は React の `useState` で管理します。
`staleTime` は30秒、`gcTime` は5分、Query と Mutation の `retry` は false、
`refetchOnWindowFocus` は false、`refetchOnReconnect` は true です。
接続確認はボタンを押したときだけ実行し、結果を `useState` に保持します。

### 保護された業務 API

公開のヘルスチェックには `api`、認証フォームには `useAuth()` の操作、
保護された業務 API には [protectedApi](src/api/protectedApi.js) を使います。
認証情報や CSRF は共通処理に任せます。以下は契約確認後に使う例です。現時点で業務 API はありません。

```js
import { protectedApi } from "@/api/protectedApi"

protectedApi.get(path, { params, signal, replay })
protectedApi.post(path, body, { signal })
protectedApi.put(path, body, { signal })
protectedApi.patch(path, body, { signal })
protectedApi.delete(path, { signal })
```

上記は呼び出し形式の一覧です。一括実行しないでください。TanStack Query では次のように使います。
`readPath` は再送安全性を確認した読み取り先、`writePath` は変更先です。必要に応じて支店の識別子もキーに含めます。

```js
import { useQuery, useMutation, useQueryClient } from "@tanstack/react-query"
import { protectedApi } from "@/api/protectedApi"
import { getApiErrorKey } from "@/api/errorMessages"

export function useResource({ domain, userId, tenantId, resource, filters,
  readPath, writePath, showError, checkOutcome }) {
  const client = useQueryClient()
  const queryKey = [domain, userId, tenantId, resource, filters]
  const query = useQuery({
    queryKey,
    queryFn: ({ signal }) => protectedApi.get(readPath, { params: filters, signal, replay: true }),
    retry: false,
  })
  const mutation = useMutation({
    mutationFn: ({ body, signal }) => protectedApi.post(writePath, body, { signal }),
    retry: false,
    onSuccess: () => client.invalidateQueries({ queryKey }),
    onError(error) {
      if (error.dispatched && (error.status == null || error.status >= 500)) {
        checkOutcome()
        return
      }
      if (error.kind !== "cancelled") showError(getApiErrorKey(error))
    },
  })
  return { query, mutation }
}
```

`mutation.mutate({ body, signal })` は利用者の操作で呼びます。例は成功応答で変更が確定する契約を想定しています。
`showError` は翻訳キーを表示する関数、`checkOutcome` は結果確認を案内する画面側の関数です。
送信後のキャンセルも含め、成否不明なら確認済みの照会手段か運用手順で確認し、安易に再送しません。
アカウント変更後に旧利用者の処理内容を表示しないでください。

- `get(path, { params, signal, replay })` のオプションは省略可能です。`params` は英字で始まる
  英数字・`_`・`-` のキーに文字列・有限数・真偽値を指定する平坦なオブジェクトです。
  制御文字、認証関連のキー、Bearer や JWT に似た値は拒否します。
- `post(path, body, { signal })`、`put`、`patch` は JSON オブジェクトまたは配列（最大32階層）、
  `delete(path, { signal })` は本文なしです。`signal` は任意の AbortSignal です。
  Authorization・CSRF などのヘッダー、Axios 設定、multipart、バイナリ、ストリームは非対応です。
  成功時は `application/json` または `application/problem+json` を解析した値、204 は `null` を返します。
- パスは `/` で始め、各区間は半角英数字・`_`・`-` に限定します。大文字小文字を問わず先頭の `api`、`auth`、
  `public`、`health`、`actuator`、末尾の `/`、クエリの直接記述、エンコード済みパスは禁止です。
- 確認済みセッションが必要です。期限切れなら送信前に共通の更新を待ちます。
  副作用がなく再送可能と確認した GET だけ `replay: true` にします（既定は無効）。
  401 `AUTH_ACCESS_TOKEN_INVALID` の場合だけ、同じセッションで別の有効なトークンを使うか
  更新を共有し、最大1回再送します。更新失敗は更新側の ApiError、再度の401はそのまま返します。
  比較するのは送信時と現在のトークン文字列です。有効期限やオブジェクトが異なるだけでは交換済みと判断しません。
  `SECURITY_UNAUTHORIZED`、未知の401、403、429、500、503、通信失敗、タイムアウト、キャンセル、
  再送未許可の GET、変更操作、公開・認証 API はこの復旧の対象外です。変更前の期限更新は行います。
- 変更時の ApiError は `dispatched: false` なら業務リクエスト送信前です。
  `true` は送信段階に入ったことだけを示します。サーバーでの実行は保証されず、通信断・中断・時間切れは処理結果が不明です。状態確認後、利用者の操作で再試行します。
  CSRF 発行中の中断は応答またはタイムアウトまでロックを保持します。遅延した Set-Cookie の順序は保証できません。
- Query と Mutation の `retry: false` を維持し、Query の signal を渡します。
  キーには実際の利用者・テナント・必要な支店の範囲を含め、認証情報は含めません。
  同一セッションの更新ではキャッシュを維持し、利用者変更・失効時は破棄して古い応答を拒否します。
  キャッシュ削除や中断でサーバー処理は取り消せません。テナントの認可は必ずサーバーで行います。

### コミュニティ画面の仮データ

コミュニティ画面（`/community`）は実 API（`/api/boards` など）を使います。
会社選択の画面ができるまでは、開発サーバーに限って仮データに切り替えて画面を確認できます。
`frontend/.env.local`（Git に含めない）に次の1行を書き、開発サーバーを起動し直します。

```dotenv
VITE_COMMUNITY_API_MODE=mock
```

- 仮データを使うのは `npm run dev` のときだけです。`npm run build` では設定に関係なく実 API を使います。
- 実 API でエラーが起きても仮データには切り替えません。
- 仮データでは URL に `?mock=empty` または `?mock=error` を付けると、空の一覧と通信エラーを確認できます。

## デザインシステム

ライトモードを基本に、操作には青、背景や本文には Zinc を使います。
色は [index.css](src/index.css) の `:root` で定義し、`@theme inline` で Tailwind に渡します。
画面ごとに色コードを繰り返さず、用途に合うクラスを選びます。

| 用途 | CSS 変数と色 | クラスの例 |
| --- | --- | --- |
| 主な操作・フォーカス | `--primary`、`--ring` #2563EB、`--primary-foreground` #FFFFFF | `bg-primary text-primary-foreground`、`outline-ring` |
| ホバー | `--primary-hover` #1D4ED8 | `hover:bg-primary-hover` |
| 選択中のメニュー | `--accent` #EFF6FF、`--accent-foreground` #1D4ED8 | `bg-accent text-accent-foreground` |
| 画面・カード | `--background` #FAFAFA、`--card` #FFFFFF | `bg-background`、`bg-card` |
| 本文・補足 | `--foreground` #18181B、`--muted-foreground` #52525B | `text-foreground`、`text-muted-foreground` |
| 補助的な背景 | `--secondary`、`--muted` #F4F4F5 | `bg-secondary`、`bg-muted` |
| 区切り線・入力欄の枠 | `--border` #E4E4E7、`--input` #71717A | `border-border`、`border-input` |
| 正常・注意・エラー | `--success` #15803D、`--warning` #B45309、`--destructive` #DC2626 | `bg-success`、`bg-warning`、`bg-destructive` |

入力できる場所が分かるように、入力欄には区切り線より濃い枠を使います。
状態は色だけで伝えず、接続確認の「正常応答」のような文言を添えます。
一般の文字は背景とのコントラスト比 4.5:1 以上、操作に必要な境界は 3:1 以上を目安に確認します。

### 文字・余白・共通 UI

- フォントは system-ui、Hiragino Sans、Yu Gothic UI、Malgun Gothic、sans-serif の順です。
  外部フォントは追加せず、日本語と韓国語の両方で改行や文字切れを確認します。
- ページ見出しは 24〜30px（PageHeader は 24px）、節見出しは 20px、カード見出しは 16px、
  本文は 14〜16px、補足ラベルは 12px が目安です。Input と Textarea は `md` 未満で 16px です。
- 余白は 4・8・12・16・24・32・48px を基本にします。角丸は Button と Input が 8px、Card が 10px です。
  既存の shadcn/ui 部品の枠と影を使い、必要な場合だけ `className` で調整します。
- [Button](src/components/ui/button.jsx) の `variant` は主操作の `default`、危険な操作の `destructive`、
  補助操作の `outline`・`secondary`・`ghost`、リンク風の `link` です。画面遷移には `asChild` と Link を使います。
  モバイルの主操作は高さ 44px、メニューの開閉は 44×44px を確保します。小さいサイズを使う場合はタップ領域を確認します。

## 画面に合うレイアウトを選ぶ

[ルーター](src/app/router/router.jsx) はモジュール内で一度だけ生成します。
公開画面とログイン後の画面は別々のレイアウトを使い、各レイアウトの `main` 内にある `Outlet` に子画面を表示します。

```text
PublicLayout
  /                  HomePage
  GuestRoute
    /signup          SignupPage
    /verify-email    VerifyEmailPage
    /login           LoginPage
  *                  NotFoundPage
ProtectedRoute
  AppLayout
    /app             AccountPage
```

[ホーム](src/pages/HomePage.jsx)では常に接続確認ができます。未ログイン時はログイン・会員登録・
メールアドレス認証へのリンク、ログイン後はアカウント情報へのリンクだけを表示します。

- [GuestRoute](src/app/router/GuestRoute.jsx) は認証済みの利用者を `/app` に移動します。
  ログインの成功時もこの経路を使います。
- [ProtectedRoute](src/app/router/ProtectedRoute.jsx) は認証処理中に待機表示を出し、
  復元・更新中は未確認の内容を隠し、未認証が確定した場合は `/login` に移動します。どちらのガードも履歴を置き換えます。
- [AccountPage](src/pages/AccountPage.jsx) は本人確認済みの表示名、メールアドレス、ユーザー ID、
  会員ステータスを表示します。画面の制御だけでは API を保護できません。
  バックエンドで操作ごとに認証・認可を行い、ログインだけで会社・店舗の権限を判断しないでください。

| [components/layout/](src/components/layout/) のファイル | 役割 |
| --- | --- |
| [PublicLayout.jsx](src/components/layout/PublicLayout.jsx) | 本文へのスキップリンク、ブランドと LanguageSwitcher を置くヘッダー、本文、フッター |
| [BrandLogo.jsx](src/components/layout/BrandLogo.jsx) | Link2 アイコンとサービス名。リンク先は親が指定 |
| [AuthLayout.jsx](src/components/layout/AuthLayout.jsx) | 公開ページ内の認証用カード。最大幅 448px |
| [AppLayout.jsx](src/components/layout/AppLayout.jsx) | 業務画面のスキップリンク、サイドバー、ヘッダー、`main` と `Outlet` |
| [AppHeader.jsx](src/components/layout/AppHeader.jsx) | 言語切り替えと、狭い画面でのブランド・メニューボタン |
| [AppSidebar.jsx](src/components/layout/AppSidebar.jsx) | デスクトップのブランドとスクロール可能なメニュー |
| [AppNavigation.jsx](src/components/layout/AppNavigation.jsx) | 共通のメニュー配列を NavLink の一覧に変換 |
| [MobileNavigation.jsx](src/components/layout/MobileNavigation.jsx) | Radix Dialog を使った左側のドロワー |
| [PageHeader.jsx](src/components/layout/PageHeader.jsx) | 業務ページの見出し、説明、操作ボタン |

### 認証ページの組み立て方

会員登録・メール認証・ログインの各ページで AuthLayout を使います。`title` は `h1`、`children` はフォームなどの本文です。
`description`（説明）と `actions`（下部の補助操作）は省略できます。
AuthLayout は表示を担当し、認証状態の管理やルートの保護は行いません。

```jsx
import { AuthLayout } from "@/components/layout/AuthLayout"

export function AuthPage({ title, description, children, actions }) {
  return (
    <AuthLayout title={title} description={description} actions={actions}>
      {children}
    </AuthLayout>
  )
}
```

### 業務ルートとメニューの追加方法

AppLayout は ProtectedRoute の下に置きます。ヘッダーや `main` の重複を避けるため、
PublicLayout と AppLayout は別のルートにします。子ページにも `main` は追加しません。

[現在のルート定義](src/app/router/router.jsx)では `homeTo="/app"` を指定し、
`navigation` に `{ to: "/app", labelKey: "account.title", icon: UserRound, end: true }`
の 1 件だけを渡します。子ルートを実装してから必要なメニュー項目を追加してください。

- `navigation` の初期値は `[]` です。空の場合はサイドバーとメニューボタンを表示しません。
  `homeTo` を省略するとブランドはリンクになりません。
- `to` は配列内で一意の実装済みパス、`labelKey` は日韓両方にあるキーです。
  `icon` は任意です。`end: true` では子パスまで選択中にしません。
- パソコンとモバイルで同じ配列を使います。権限別の絞り込みは今後、呼び出し側で行います。
  メニューを隠しても API へのアクセスは防げないため、バックエンドで必ず認可します。

### 業務ページの見出し

PageHeader は `title` を `h1` として表示します。AuthLayout と同様に、ページ側で `h1` を重ねません。
`description`、`actions`、`className` は任意です。翻訳済みの文言と操作を渡し、検索や絞り込み、API 通信は各機能で扱います。

```jsx
import { PageHeader } from "@/components/layout/PageHeader"
import { Button } from "@/components/ui/button"

export function WorkPage({ title, description, actionLabel, onAction, children }) {
  return (
    <>
      <PageHeader
        title={title}
        description={description}
        className="mb-6"
        actions={<Button type="button" onClick={onAction}>{actionLabel}</Button>}
      />
      {children}
    </>
  )
}
```

### 画面幅・キーボード操作の確認

- `lg`（64rem、ブラウザーの既定設定では通常 1024px）以上では幅 256px のサイドバーを使います。
  AppHeader の最小高さは約 64px、本文の余白は小さい画面から順に 16px、`sm` で 24px、`lg` で 32px です。
  `lg` を変更するときは MobileNavigation の `matchMedia` も同じ値に更新します。
- `lg` 未満では幅 288px（最大 90vw）のドロワーを使います。メニューを開くとフォーカスが内部に移り、
  Tab と Shift+Tab で内部を循環します。背景のスクロールをロックし、長いメニューは内部でスクロールできます。
- Esc、閉じるボタン、背景のクリックで閉じ、開くボタンにフォーカスを戻します。同じ項目の再選択や履歴移動でも閉じます。
  デスクトップに切り替えるとロックとオーバーレイを解除し、本文にフォーカスを移します。
- Tab でスキップリンクを表示し、Enter で URL を変えずに唯一の `main` へ移れることを確認します。
  見出しの順序、フォーカスの輪郭、選択中のリンク（`aria-current`）、言語ボタン（`aria-pressed`）、
  Dialog.Title の読み上げ用の名前を確認します。動きを減らす設定も尊重します。
- 日韓両言語で 320px、375px、768px、1023px、1024px、1440px を確認し、長い見出しや複数の操作が
  画面外にはみ出さないかを調べます。検証専用のルートは残しません。
  これらの確認だけでサービス全体の WCAG 適合を保証することはできません。

## 共通部品の使い方

以下は使い方の例です。ルートや API は追加しません。
既定の文言は各部品が翻訳し、独自の文言は呼び出し側で翻訳して渡します。

```jsx
import { useTranslation } from "react-i18next"
import { getApiErrorKey } from "@/api/errorMessages"
import { LoadingState } from "@/components/common/LoadingState"
import { ErrorState } from "@/components/common/ErrorState"
import { EmptyState } from "@/components/common/EmptyState"

export function Results({ loading, error, empty, retry, retrying, children }) {
  const { t } = useTranslation()
  let content = children
  if (loading) {
    content = <LoadingState />
  } else if (error && error.kind !== "cancelled") {
    content = (
      <ErrorState message={t(getApiErrorKey(error))} onRetry={retry} retrying={retrying} />
    )
  } else if (empty) {
    content = <EmptyState />
  }
  return content
}
```

状態部品は API を呼びません。
`onRetry` を省くと再試行ボタンは表示されず、`retrying` が true の間は無効になります。
取得成功後にデータがない場合は EmptyState に任意の `action` を渡せます。

### フォームと検証

次は一般的な入力例です。実際の会員登録ではありません。親から翻訳済みのラベルと保存関数を渡します。
FormField の子は Render Prop です。渡された属性を入力欄に展開するとラベル・説明・エラーが ID で結び付きます。
`register` と `Controller` の両方を使えます。

```jsx
import { useForm } from "react-hook-form"
import { zodResolver } from "@hookform/resolvers/zod"
import { z } from "zod"
import { useTranslation } from "react-i18next"
import { FormField } from "@/components/common/FormField"
import { FieldError } from "@/components/common/FieldError"
import { Input } from "@/components/ui/input"
import { Button } from "@/components/ui/button"
import { setServerErrors } from "@/lib/formErrors"

export function NameForm({ label, submitLabel, save }) {
  const { t } = useTranslation()
  const schema = z.object({
    name: z.string().trim().min(1, { error: t("validation.required") }),
  })
  const { register, handleSubmit, setError, formState: { errors, isSubmitting } } =
    useForm({ resolver: zodResolver(schema), defaultValues: { name: "" } })

  async function submit(values) {
    try {
      await save(values)
    } catch (error) {
      setServerErrors(error, setError, { displayName: "name" }, t)
    }
  }

  return (
    <form noValidate onSubmit={handleSubmit(submit)}>
      <FormField label={label} required error={errors.name}>
        {props => <Input {...register("name")} {...props} />}
      </FormField>
      <FieldError message={errors.root?.server?.message} />
      <Button type="submit" disabled={isSubmitting}>{submitLabel}</Button>
    </form>
  )
}
```

[setServerErrors](src/lib/formErrors.js) は許可したサーバー項目だけをフォーム名に変換します。
例では displayName を name に対応させます。未登録項目は `root.server` にまとめます。

## 日本語と韓国語

[初期化](src/i18n/index.js)で日本語（ja）を初期言語とフォールバックに設定しています。
韓国語（ko）にも切り替えられます。HTML の lang も同期します。
言語設定は localStorage の `tsunagu-work.language` に ja または ko として保存します。
保存できない環境でも表示中のページでは切り替えられます。

1. [日本語](src/i18n/locales/ja/)と[韓国語](src/i18n/locales/ko/)の同じファイルに同じキーを追加します。
   既存の機能別ファイルに合わせます。業務と割当の画面文言は common.json の `task`、報告の画面文言は同ファイルの
   `reports` と reports.json の `reportFlow` にあります。API エラーと入力検証はそれぞれ errors.json と validation.json です。
2. 既定の translation 名前空間で `const { t } = useTranslation()` を使います。
   例は `t("health.title")`、数値の埋め込みは `t("validation.minLength", { min: 2 })` です。
3. 両言語で変数名（例 `{{min}}`）をそろえ、画面にキーが残らないことを確認します。

共通レイアウトでは `layout.home`、`layout.navigation`、`layout.openMenu`、`layout.closeMenu`、
`layout.menuTitle`、`layout.skipToContent` を使います。言語切り替えはレイアウトに任せ、子ページには重ねて置きません。
業務のタイトル・本文、報告のメモ・差し戻し理由、掲示板の投稿・コメントなどの原文は言語切替後も保持します。

ステータスを表示する際は、業務・割当・報告それぞれのラベルを使います。フィルターの値と API には既存の内部値を使います。
表示用の日時には [formatDateTime](src/lib/formatDateTime.js) を使い、`i18n.resolvedLanguage` を渡します。
業務・割当・報告ではブラウザーのタイムゾーン、掲示板・通知では JST、招待の有効期限では UTC を維持します。
空または無効な日時の戻り値は `null` です。画面に応じて `common.dateUnavailable` または期限未定のラベルを表示します。

[i18n の回帰テスト](test/i18nResources.test.js)では、読み込まれたリソース、両言語のキー・補間変数、画面で参照するキーを確認します。

## 会員登録からログインまで

### 入力と画面遷移

1. [会員登録](src/pages/SignupPage.jsx)の [SignupForm](src/features/auth/components/SignupForm.jsx) で
   表示名、メールアドレス、パスワードと確認用パスワードを入力します。
   [signupSchema](src/features/auth/schemas/signupSchema.js) は表示名の前後の空白を除き、
   UTF-16 で 100 コード単位以内か、パスワードが一致するかを調べます。確認用の値は送信しません。
2. 登録後の会員は `PENDING` です。登録結果とメールの送信結果を分けて表示します。
   `SENT` は送信済み、`NOT_SENT` は未送信、`NOT_CONFIRMED` は送信結果が不明です。
   受信状況を確認し、必要ならメール認証画面で再発行してください。登録を自動でやり直すことはありません。
3. [メールアドレス認証](src/pages/VerifyEmailPage.jsx)の [VerifyEmailForm](src/features/auth/components/VerifyEmailForm.jsx)
   にメールアドレスとパスワードを再入力します。[認証用スキーマ](src/features/auth/schemas/verifyEmailSchema.js)
   は半角数字 6 桁を文字列として扱い、先頭の 0 も保持します。改行を含む貼り付けは無効です。
   既定では発行から 5 分で失効し、入力を 5 回間違えた場合も再発行が必要です。
   再発行はコードなしで実行でき、認証と同時には送信できません。
   再発行が成功すると入力済みのコードを消去し、`SENT` または `NOT_CONFIRMED` に応じて案内します。
4. 認証が完了すると `ACTIVE` になります。「ログインへ進む」から[ログイン画面](src/pages/LoginPage.jsx)に移動し、
   メールアドレスとパスワードを入力します。自動ログインや入力値の引き継ぎはありません。

全フォームが [credentialsSchema](src/features/auth/schemas/credentialsSchema.js) と
[入力検証関数](src/features/auth/lib/inputValidation.js) を共有します。メールアドレスは Java の
`strip()` に合わせて前後の空白を除き、小文字化してから表示可能な ASCII 文字（空白を除く）で
254 文字以内か、メール形式に合うかを確認します。パスワードは変換・切り詰めをせず、
8 コードポイント以上、UTF-8 で 72 バイト以内とします。空白のみ、NUL、不正なサロゲートは拒否します。

### 認証 API と CSRF

[authApi.js](src/features/auth/api/authApi.js) が [共通 Axios](src/api/client.js) を通じて通信し、
成功時の HTTP ステータスとレスポンスの構造を検証します。表のパスはブラウザーから見た URL です。

| メソッド | パス | 関数 | 成功時の結果 |
| --- | --- | --- | --- |
| GET | `/api/auth/csrf` | `getCsrfToken` / `withCsrfToken` | 200、ヘッダー名、パラメーター名、トークン |
| POST | `/api/auth/signup` | `signup` | 201、登録情報とメール送信状態 |
| POST | `/api/auth/resend-verification-code` | `resendVerificationCode` | 200、再発行後のメール送信状態 |
| POST | `/api/auth/verify-email` | `verifyEmail` | 200、会員情報と認証日時 |
| POST | `/api/auth/login` | `login` | 200、Access Token 候補と会員情報 |
| POST | `/api/auth/refresh` | `refresh` | 200、本文なしで要求し、更新候補と会員情報を受信 |
| POST | `/api/auth/logout` | `logout` | 204、要求・応答ともに本文なし。Bearer は付けない |
| GET | `/api/auth/me` | `getMe` | 200、現在の会員情報 |

各 POST は内部で [withCsrfToken](src/features/auth/lib/csrfToken.js) を呼び出します。
CSRF の GET と POST は一組で実行し、重複要求を拒否します。画面側で GET を追加しないでください。
JSON の `headerName`（`X-XSRF-TOKEN`）、`parameterName`（`_csrf`）、`token` を確認し、
JSON のトークンをヘッダーに設定します。Cookie の保持・送信はブラウザーに任せます。
取得に失敗した場合は POST を送信しません。403 やタイムアウトでも自動再送しません。

ログイン時の `AUTH_LOGIN_FAILED` は会員の有無、認証状況、パスワードのどれが原因かを区別せずに表示します。
429 ではエラーコードに応じて案内し、リクエスト制限の待ち時間は有効な `Retry-After` がある場合だけ表示します。

### 認証の所有者と処理順序

[アプリの認証所有者](src/app/providers/authOwner.js) は React の外で一度初期化します。
[AuthProvider](src/features/auth/context/AuthProvider.jsx) は QueryClientProvider の内側、RouterProvider の外側で
状態を購読します。StrictMode の再購読で復元を重ねません。フォームは [useAuth](src/features/auth/hooks/useAuth.js)
経由で `signup`、`verifyEmail`、`resendVerificationCode`、`signIn` を呼びます。
Context にトークンや制御 ID は含めません。

1. **ログイン** — [Coordinator](src/features/auth/lib/refreshCoordinator.js) が排他ロック内で新しい epoch の
   `pending` を記録し、CSRF → Login → Me の順に実行します。通信開始時刻と正の `expiresIn` から期限を算出し、
   Bearer 形式と期限を検査します。候補を使うのは認証内部のクエリなし GET Me です。両応答が ACTIVE、
   利用者 ID と正規化メールが一致することを確認します。ローカルログインでは入力メールとの一致も必要です。期限を再確認し、
   `ready` の書き込みと読み戻し後に[メモリ](src/features/auth/lib/accessToken.js)へ確定し、Me の情報を公開します。
2. **復元** — [Owner](src/features/auth/lib/authOwner.js) が許可オリジン、ブラウザー機能、制御記録を確認します。
   Login・Refresh の `ready` または `pending` ならロックを待ち、再読で許可された場合だけ CSRF → Refresh → Me を実行します。
   Logout の `pending` では終了処理の確認だけを行います。
   通常の更新では直前の利用者との一致も必要です。HttpOnly Cookie はブラウザーに任せます。
3. **自動更新** — 確定時の残り時間の半分と30秒の短い方だけ期限より早く、確定から最低5秒後を目安にします。
   非表示中はタイマーによる更新を保留します。`focus`、`pageshow`、`visibilitychange` で再照合し、
   期限切れなら表示を保留します。通常の `pagehide` で破棄し、BFCache 保存時は維持します。
   HMR は前所有者の認証処理終了を待ちます。更新失敗時は状態に従い認証を解除・停止し、Refresh 自体を再送しません。
4. **保護要求** — [内部クライアント](src/api/protectedClient.js) は確立済みの所有者とローカル世代を固定します。
   匿名要求から復元は始めません。更新はタイマー・事前確認・401 復旧で共有し、送信直前に有効な Bearer を付けます。
   成功・失敗の受け渡し前にも照合し、世代変更や破棄後なら `cancelled` とします。
5. **変更** — タブ内で順番を待ち、必要な更新をロック取得前に済ませます。取得後に制御記録・期限を読み直し、
   CSRF を取得して再確認し、Bearer と CSRF を付けて送信します。終了を確認してロックを解放します。
   変更中に更新期限が来たら、その操作の終了を一度待ちます。ロック内で更新を待たず、変更用の認証記録も作りません。

`useAuth` は描画時にも期限を確認します。ProtectedRoute は有効な利用者が残る更新中のみ保護内容を維持します。
GuestRoute は復元・更新中に待機し、認証確定で `/app`、利用不可ならエラーを表示します。
Owner は新規ログインや認証喪失、別 epoch の検出時に QueryClient 全体をクリアします。

### ログアウトと画面表示

デスクトップのサイドバーとモバイルのドロワーの下部に共通の [LogoutButton](src/features/auth/components/LogoutButton.jsx) を置きます。
`useAuth().signOut()` の実行中はボタンを無効にし、重複呼び出しには同じ Promise を返します。
`loggingOut` の間は両ルートで待機表示に切り替え、保護画面と入力フォームを隠します。ボタンが消えても処理は Owner が続けます。

1. 対象を固定し、通信を待たずにタブ内の世代（generation）を進めます。更新タイマーを止め、
   メモリ上の Access Token と利用者情報を破棄し、QueryClient をクリアします。新しい保護要求を止め、
   古い Login・Refresh・Me や保護要求の応答を受け取っても、以前の状態を復元しません。
2. 先行処理の終了をロックの外で待ちます。送信済みの認証 POST は途中で打ち切らず、結果不明なら後続の Logout も送りません。
   同じ Web Lock を取得して対象を再確認し、別のログインに替わっていればそのセッションには触れません。
3. 新しい epoch で `logout / pending` を保存し、CSRF GET の検証後に [Logout POST](../docs/auth/logout-api.md) を1回だけ送ります。
   自動再送はしません。サーバーは対象を特定できる場合に Family を失効させ、正常時に削除用 Cookie を返します。
   Refresh Cookie がなくても 204 になるため、応答だけで特定の Family の失効は証明できません。

`/app` からは待機後に `/login` へ履歴を置き換えて移動します。[ログイン画面](src/pages/LoginPage.jsx)では
通常のログイン要求より終了通知を優先します。日本語・韓国語ともに次の `auth` 配下のキーを使います。

| 観測した結果 | 表示と次の操作 |
| --- | --- |
| 操作したタブで空の 204 を受け、同じ操作の `blocked` を保存・確認 | `loggedOut`。明示ログインが可能 |
| CSRF 取得失敗などで POST 未送信 | `logoutNotSent`。ローカル終了のみ。記録が `blocked` なら明示ログインが可能 |
| 403 `SECURITY_ACCESS_DENIED`、429 `AUTH_RATE_LIMIT_EXCEEDED`、503 `AUTH_RATE_LIMIT_UNAVAILABLE` | `logoutFailed`。既知の拒否として `blocked`。429 の有効な待ち時間は `logoutWait` で表示 |
| 送信後の応答消失、タイムアウト、想定外の応答、上記以外の 5xx | `logoutUnconfirmed`。`uncertain` では GuestRoute がフォームを隠し、[明示的な復旧](#結果不明からの明示的な復旧)を案内 |
| 別タブの Logout を新たに検出 | `sessionEndedElsewhere`。`blocked` だけでサーバー成功とは判断せず、`uncertain` なら未確認の案内に切り替える |

ロックや保存に失敗して安全に制御できない場合も、そのタブの認証を停止します。開始記録を書けなければ他のタブへの伝達は保証できません。
204 の後でも完了を記録できなければ成功を表示しません。
通知はメモリ上の状態です。明示ログインが成功すると以前の通知や待ち時間は残りません。
購読者の例外で他の購読者への通知やバックグラウンドの終了確認を中断しません。

### タブ間の制御記録

[Auth Session Control](src/features/auth/lib/authSessionControl.js) は Web Lock `tsunagu-work.auth` を共有し、
localStorage の `tsunagu-work.auth.control` に次の6項目だけを保存します。

| 項目 | 内容 |
| --- | --- |
| version | 数値 `1` |
| epoch | UUID v4。Login と Logout の開始時に新規作成し、同一セッションの Refresh では維持 |
| revision | 正の整数。永続状態の遷移ごとに増加 |
| operation | epoch と異なる UUID v4。操作ごとに発行 |
| kind | `login` / `refresh` / `logout`。Logout は `ready` 不可 |
| state | `pending` / `ready` / `blocked` / `uncertain` |

- `pending` は処理中です。前の所有者がロックを解放しても残る場合は `uncertain` にします。
- `ready` は更新を試せる状態です。認証済みの証明は Me で行います。
- `blocked` は自動復元を停止します。明示ログインは可能です。
- `uncertain` は送信後の結果不明などを示し、通常ログインでも回避できません。
  一部の種類だけは利用者の明示操作による[復旧](#結果不明からの明示的な復旧)で終了できます。
- `missing` は記録なし、`unavailable` は機能不足・記録破損などのローカル状態です。どちらも保存値ではありません。
  記録なしで Cookie だけからは復元しません。

タブ内の世代は無効化と明示ログイン確定で進みます。タブ間では epoch でセッションの入れ替わりを、
operation で個々の操作を区別します。起動時に残っていた `logout / blocked` を新しい別タブの通知として表示しません。
別タブの `logout / pending` は排他ロック取得後に再読し、同じ epoch・operation・revision のまま
`pending` なら `uncertain` にします。別の Login は上書きせず、後続の Logout が保留中なら改めて確認し、
`whenSettled()` はその確認の終了も待ちます。

BroadcastChannel の変更通知と storage イベントは
再読のきっかけです。通知だけでは認証しません。記録削除、ブラウザー終了、保存領域の分離、
別オリジン、協調しないクライアントがあると処理の連続性を保証できません。記録を手動で消さないでください。

### 結果不明からの明示的な復旧

発表前リハーサル（2026-12）で、通常の Chrome で再読み込みとアカウント切替を繰り返した後に
`{ kind: "refresh", state: "uncertain" }` が残り、ログイン画面に進めなくなりました。
シークレットウィンドウやサイトデータ削除では回避できますが、製品の解決策ではありません。

**原因**：アクセストークンはメモリだけに保持するため、再読み込みのたびに起動時の Refresh を行います。
Refresh は `pending` を保存してから CSRF GET、Refresh POST、Me 確認を行い、Me 確認後に `ready` にします。
この間に文書が破棄されると失敗処理が動かず、`pending` が残ります。次の文書は排他ロック取得後に
前の所有者が完了しなかったと判断し、`uncertain` にします。Refresh POST が届いたか、Rotation 後の
Set-Cookie が適用されたかは判断できないため、同じ Cookie での再送は禁止です。
CSRF GET 中（未送信）や Me 確認中（応答受信済み）の破棄も同じ記録になり、区別できません。
リハーサル当時の最初の分岐は記録されていません。上記はテストで再現した経路です（`authSessionControl.test.js`）。

**復旧できる種類**：`uncertain` の `kind` が `refresh`・`tenant-context`・`logout` の場合だけです。
Refresh と会社選択は同じ Family 内で Rotation し、Logout は Family を発行しません。そのため、
このブラウザーに Refresh Cookie が残っていれば、旧 Token（ACTIVE / USED）でも新 Token でも同じ Family に属し、
[Logout API](../docs/auth/logout-api.md) はどちらでもその Family を失効させます。失効後の Family は Rotation できません。
`login` の結果不明は、ブラウザーの Cookie と新しく発行された可能性のある Family が一致する保証がないため対象外です。
従来どおり停止し、別のブラウザーの利用または管理者への連絡を案内します。

**手順**（[authSessionControl.js](src/features/auth/lib/authSessionControl.js) の `recover`）：

1. 画面に「セッションを安全に終了して再ログイン」を表示するのは、Owner が上記の種類と確認した場合だけです。
2. ボタン押下時に現在の記録を意図として固定し、タブ内の世代を進めて Access Token・Query Cache・Google 処理を破棄します。
   重複押下は同じ処理を共有し、Login・Refresh・CSRF 処理は `busy` になります。
3. Web Lock `tsunagu-work.auth` を取得して記録を再読し、epoch・operation・revision が意図と一致しなければ中止します（別タブで先に復旧した場合など）。
4. CSRF GET の後、POST の直前に新しい epoch で `logout / pending` を保存し、Logout POST を1回だけ送ります。
   送信前の失敗では記録を変えません。
5. 空の 204 を受信した場合だけ `logout / blocked` を保存し、ログイン画面に `recovered` を表示します。
   以降は通常の明示ログインが可能です。他のタブは `sessionEndedElsewhere` を表示します。
6. 403・429・5xx・通信断・タイムアウト・想定外の応答では `logout / uncertain` を保存し、停止を続けます。
   自動再送はしません。理由と Retry-After を表示し、利用者が再度押した場合だけ同じ手順を繰り返します。

`uncertain` を観測したタブは、新しい epoch の `logout` 記録への遷移だけを受け入れます。これは終了方向の遷移だけで、
認証状態への遷移ではありません。`ready` などそれ以外の後続記録は従来どおり破損として扱います。
復旧の記録を見逃したまま次のログインを観測したタブは `unavailable` になり、再読み込みが必要です。

**限界**：204 は Cookie が無い場合も返るため、特定の Family の失効を証明しません。
復旧時点で以前の要求が残っていないことは、ロックの解放（文書の破棄または fetch の終了）に基づく推論です。
実 Chrome での Set-Cookie の適用順序は自動テストでは検証していません。発行済みの Access Token は失効しませんが、
`uncertain` を観測した時点で全タブのメモリから破棄されています。他の端末のセッションには影響しません。
同じホストの別ポート（例 5174 と 28080）は Cookie を共有するため、復旧はそのポートで発行された Family も終了させます。

**後続課題**（本対応には含まない）：

- 起動時 Refresh の CSRF GET 中、または Me 確認中に再読み込みすると、記録は `blocked` となり再ログインが必要になります（実ブラウザーで `csrf 499`・`me 499` の後に再ログインを確認）。前者は未送信、後者は受信済みのため、`pending` を POST 直前に記録する、受信時点で `ready` にするなどで軽減できますが、既存テストの契約変更を伴うため別途合意が必要です。
- `login` の結果不明は復旧できません。発行された可能性のある Family を特定できないため、サーバー側の結果照会や冪等性などの設計が必要です。

Docker の Vite（バインドマウント）では、短い間隔で連続編集した認証モジュールの変更を取りこぼし、途中の版を配信し続けることがあります（例：`recoverSession is not a function`）。配信内容がディスクと異なる場合はファイルの更新時刻を変えて再読込させ、タブを強制再読み込みしてから確認します。

**手動確認**（パスワード・Cookie・トークンを記録しない）：

1. 通常の Chrome で http://localhost:28080/login からテストアカウントでログインし、`/app` を表示します。
2. DevTools の Network で Throttling を「Slow 4G」にし、Cmd+R を素早く繰り返します。`/api/auth/refresh` の送信中に再読み込みされると、
   次の画面で「ログイン状態を確認できません」と復旧ボタンが表示されます（再現しない場合は回数と条件を記録します）。
3. Throttling を戻してボタンを押します。CSRF GET と Logout POST が各1回、204 であること、ログイン画面に終了通知が出ることを確認します。
4. 再度ログインし、会社選択・新しいタブの `/login`（`/app` に移動）・再読み込み後の復元が通常どおりであることを確認します。
5. 失敗時の表示は Network の「Offline」にしてボタンを押して確認します。停止が続き、自動再送されないことを確認します。

## ローカルでの認証統合確認

共有環境で会員登録やログインを行う場合は、作業ごとに明示的な承認を得て、許可されたテストアカウントだけを使います。
作業前に [API 設計](../docs/auth/api-design.md)、最新の main のコントローラー、DTO、セキュリティ設定、
エラーコード、統合テストを照合します。動作中のイメージのリビジョンは別途確認します。
ヘルスチェックの成功だけではソースの版は判定できません。

### 準備

- Spring Boot、MySQL、Redis、Nginx、Mailpit が起動していることを確認します。
  Docker を検証する場合は Nginx の認証 URL を開き、独立 Vite を検証する場合は `/api/` の転送先を確認します。
  実環境の確認ではスタブやテスト用の認証状態を使いません。
- [メール設定](../docs/auth/mail-setup.md) と実行環境を照合します。[Compose](../compose.yaml) の既定では
  バックエンドから `mailpit:1025` に送ります。実際の SMTP 接続先がローカルの Mailpit で、
  外部転送がないことを確認できるまで登録・再発行は行いません。環境変数の一覧や秘密鍵を表示しないでください。
- テスト専用の一意なアドレス（例 `fe79-integration-<日時>@example.test`）と一時パスワードを用意します。
  手順の記録には HTTP ステータスや結果だけを残し、メール本文、認証コード、パスワード、
  トークン、Cookie 値をログ・画面キャプチャ・ネットワーク記録に残しません。

### ブラウザーでの確認手順

1. [Docker](http://localhost:28080/) または [独立 Vite](http://127.0.0.1:5174/) で接続を確認し、会員登録を 1 回行います。
   各送信で CSRF の GET が 200 となり、対応する POST が 1 回だけ送られることを確認します。
   登録が 201 の場合は `PENDING` と送信状態、画面の案内を照合します。
2. [Mailpit](http://127.0.0.1:28025/) で `to:` にテスト用アドレスを指定して検索し、
   宛先が一致するメールだけを開きます。初回の 6 桁のコードと受信時刻を確認します。
3. 初回発行から既定で 60 秒以上待ち、メール認証画面でコードを空にしたまま再発行します。
   200 と送信状態を確認し、再検索して新しいメールを識別します。
   [再発行の制限](../docs/auth/email-verification-resend-flow.md)は既定で初回の再発行から 1 時間に 3 回です。
   送信結果が不明な場合も連続して再送しないでください。
4. 最新のコードで認証し、200、`ACTIVE`、会員 ID、メールアドレス、認証日時を確認します。
   自動ログインが起きず、移動先のログインフォームが空であることを確認します。
5. ログイン後、Login と Me が順に 200 となり、両方で `Cache-Control: no-store` が返ることを確認します。
   `refresh_token` は値を記録せず、HttpOnly、SameSite=Lax、Path=/api/auth、ホスト限定、
   残存期間に応じた Max-Age を確認します。ローカル HTTP で Secure が無効でも、本番では HTTPS と Secure が必要です。
6. `/app` の 4 項目と Me の応答を照合します。言語変更、画面幅の変更、戻る・進むで認証が再実行されないこと、
   有効なセッションで再読み込み後に Refresh と Me を経て復元されることを確認します。
7. エラーの確認は承認範囲内の最少回数にとどめます。高負荷、障害、タイムアウトは別のスタブ環境で再現します。
   ブラウザーの時刻を進めた検証とサーバーでの JWT 失効は区別してください。
   自分で起動したブラウザーと Vite を終了し、共有サービスやテストデータ、メールは無断で停止・削除しません。

### FE-03 で確認した結果

独立した Vite と共有のローカル API を使い、Chrome で会員登録、Mailpit での初回・再発行メールの受信、
最新コードでの認証、ログイン、Me、アカウント表示、再読み込み後の再ログインを確認しました。
重複登録は 409、再発行直後の再送は 429、旧コードは 400 でした。認証前のログインとパスワード誤りは
どちらも 401（`AUTH_LOGIN_FAILED`）でした。未送信・送信結果不明の表示や通信障害はスタブで確認しました。
実行イメージの Git リビジョンと Redis 内の Token Family の保存状態は確認していません。

### FE-09 の統合確認

[担当者の確認記録、障害別の診断、ログアウトの手動確認項目](docs/integration-verification.md)を参照してください。

## CI とトラブルシューティング

[GitHub Actions](../.github/workflows/ci.yml) のフロントエンドジョブに、ローカルでの独立テストを加えた手順です。

```sh
npm ci
npm audit --audit-level=high
node --unhandled-rejections=strict --test test/*.test.js
npm run lint
npm run build
```

順に固定版のインストール、脆弱性監査、未処理の Promise 拒否をエラーにする回帰テスト、ESLint、配信用ファイルの生成を行います。
独立テストでは失敗・スキップ・キャンセルの件数も確認します。画面、言語切り替え、接続確認はブラウザーでも確認してください。

| 症状 | 確認すること |
| --- | --- |
| Node.js の違い・インストール失敗 | `node -v` と .nvmrc、ネットワーク、npm のエラーを確認。ロックファイルを削除せず、`git diff -- package.json package-lock.json` で差分を確認 |
| ポート使用中 | 独立 Vite は 5174 を使用。Docker は `NGINX_PORT` とブラウザーの URL を一致させる |
| 接続失敗 | `http://127.0.0.1:28080/api/health` で UP を確認。変更した Nginx ポート、起動時のプロキシ設定、二重の /api を確認 |
| CORS エラー | 別ポートの API を直接呼ばず、同一オリジンの /api/ を開発プロキシに渡す。保護設定を緩めない |
| 翻訳キーが表示される | 両言語の JSON とキーの階層を確認。両方にない場合はキー自体が表示される |
| ESLint エラー | 指摘されたファイルと行を修正し、ルールを無効化せず再実行 |
| Docker だけ依存関係が古い | 起動元の Worktree とビルド時のロックファイルを担当者と確認 |

### 現在の制約と次の検討事項

- macOS では fsevents のインストールスクリプトに関する警告が出る場合があります。内容を確認せず一括承認しないでください。
- 初期 JavaScript は最小化後、gzip 圧縮前で約 770 kB あり、Vite の 500 kB 警告が出ます。FE-11 で分割や遅延読み込みを検討します。
- 権限別メニューを実装するときは、ドロワーを開いたまま権限が変わる場合の表示とフォーカスも検証します。
- 実機のタッチ操作、Safari・Firefox・VoiceOver での確認が残っています。実ブラウザーの検証と Node.js の独立テストは区別します。
- HealthCheckCard はアンマウント時に自動キャンセルしません。認証フォームのエラーは翻訳キーで保持し、表示言語に合わせて翻訳します。
- 現在の Docker イメージは開発用です。本番用イメージの作成と SPA のフォールバック設定・直接アクセス検証が残っています。
