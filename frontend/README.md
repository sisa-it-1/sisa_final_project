# Tsunagu-Work フロントエンド開発ガイド

Tsunagu-Work は、本社が店舗に業務を指示し、担当者が報告し、責任者が承認する流れを支援するアプリです。
FE-01 では React の開発基盤と日本語・韓国語の UI を整備しました。
現在のルートは `/`（開発環境の動作確認）と `*`（404）のみです。
認証、会社・店舗管理、業務指示、報告・承認、掲示板の画面は未実装です。

## 最初の起動

既存の Docker 環境でバックエンドと Nginx が起動していることを確認します。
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
| 5174 | 自分の作業ツリーの Vite。使用中なら別の空きポートに変更可 |
| 28080 | 共有 Nginx。Docker の画面と API の入口 |
| 25173 | Docker のフロントエンド単体の確認用。コンテナ内は 5173 |
| 28081 | バックエンドの直接確認用。コンテナ内は 8080 |

### API プロキシ

```text
Browser → Vite dev server → /api/ proxy → Nginx → Spring Boot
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
ブランチ名は `feature/66-frontend-foundation` の番号と機能名を担当 Issue に合わせます。

[Compose](../compose.yaml) のプロジェクト名は `sisa_final_project` です。
ポートやネットワーク、ボリュームが競合するため、別の Worktree で全サービスを二重起動しないでください。
他の作業ツリーの変更はそのまま残し、既存の Docker 環境を共有します。
マウント元は起動した側のファイルです。自分の変更は独立 Vite で確認します。

[Dockerfile](Dockerfile) は開発用です。`node:26.15.0-bookworm-slim`（Debian）を使い、
`/app` で `node` ユーザーが `npm ci` を実行し、Vite を 5173 で起動します。
Nginx は画面を `frontend:5173`、API を `backend:8080` に転送します。
コンテナ内の 127.0.0.1 はそのコンテナ自身です。Docker で API も使う場合は 28080 を開きます。
依存関係が古い場合は担当者にイメージの再ビルドを相談し、共有サービスを無断で再起動しないでください。

## 技術構成とコードの場所

JavaScript（ES Modules）と JSX を使います。TypeScript / TSX は使いません。
以下は FE-01 の解決済みバージョンです。宣言範囲は [package.json](package.json)、固定版は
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
| app/ | providers と router。AppProviders で QueryClientProvider と Toaster を共有 |
| api/ | 共通クライアント、エラー変換、翻訳キー |
| components/ui/ | Button（操作）、Card（表示枠）、Input、Label、Textarea（入力）、Toaster（通知） |
| components/common/ | LanguageSwitcher（言語）、FormField（入力枠）、FieldError（入力エラー）、LoadingState、ErrorState、EmptyState（画面状態） |
| features/health/ | 接続確認専用の API とコンポーネント |
| pages/ | HomePage、NotFoundPage の画面構成 |
| lib/ | スタイル結合、フォームエラーの共通関数 |
| i18n/ | 初期化と locales 配下の言語別 JSON |
| assets/ | 画像などの静的素材 |

auth、company、task、report、community、dashboard は実装時に必要なものだけ features 配下に作ります。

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
`kind === "cancelled"` は通知を省きます。401 で一律に更新・遷移せず、403 を CSRF と断定せず、
429 も自動再送しません。再試行の可否は各機能が決めます。
[キー変換](src/api/errorMessages.js)の例は `getApiErrorKey({ code: "AUTH_LOGIN_FAILED" })` → `errors.auth.loginFailed` です。
サーバーの detail や例外全体を画面に出さないでください。

サーバーデータは [TanStack Query](src/app/providers/queryClient.js)、画面内の状態は React の `useState` で管理します。
`staleTime` は30秒、`gcTime` は5分、Query と Mutation の `retry` は false、
`refetchOnWindowFocus` は false、`refetchOnReconnect` は true です。
接続確認はボタンを押したときだけ実行し、結果を `useState` に保持します。

## 共通部品の使い方

以下は使い方の例です。ルートや API は追加しません。
既定の文言は各部品が翻訳し、独自の文言は呼び出し側で翻訳して渡します。

```jsx
import { useTranslation } from "react-i18next"
import { getApiErrorKey } from "@/api/errorMessages"
import { LanguageSwitcher } from "@/components/common/LanguageSwitcher"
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
  return (
    <section>
      <div className="flex justify-end"><LanguageSwitcher /></div>
      {content}
    </section>
  )
}
```

言語ボタンの位置は親が決めます。状態部品は API を呼びません。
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
localStorage に保存するのは `tsunagu-work.language` の ja または ko だけです。
保存できない環境でも表示中のページでは切り替えられます。

1. [日本語](src/i18n/locales/ja/)と[韓国語](src/i18n/locales/ko/)の同じファイルに同じキーを追加します。
   画面は common.json、API エラーは errors.json、入力検証は validation.json です。
2. 既定の translation 名前空間で `const { t } = useTranslation()` を使います。
   例は `t("health.title")`、数値の埋め込みは `t("validation.minLength", { min: 2 })` です。
3. 両言語で変数名（例 `{{min}}`）をそろえ、画面にキーが残らないことを確認します。

FE-01 では各66キー、合計132文字列です。エラーコード27件と代替メッセージ9件を含みます。
対象は UI です。掲示板の投稿内容は自動翻訳しません。

## 認証実装前に確認すること

フロントの認証状態管理と認証情報の自動付与は未実装です。
[認証設計](../docs/auth/api-design.md)と最新の main の Controller、DTO、SecurityConfig、テストを照合し、
更新・ログアウト API の有無も再確認してください。

- Access Token はメモリだけに保持し、トークンを localStorage や sessionStorage に保存しません。
  Refresh Token はサーバー管理の HttpOnly Cookie に任せます。
- CSRF 保護を維持します。`GET /api/auth/csrf` の JSON の headerName と token を使い、
  Cookie はブラウザに送信させます。Cookie を直接読み取ったりヘッダーに転記したりしません。
- 外部オリジンへの認証情報送信、機密情報のログ出力、`VITE_` 変数への秘密鍵設定は禁止です。
- 認証失敗時の無限再試行を避けます。利用者変更時の実行中リクエストの取消と利用者別キャッシュ削除は認証実装時に追加します。

## CI とトラブルシューティング

[GitHub Actions](../.github/workflows/ci.yml) のフロントエンドジョブと同じ順序です。

```sh
npm ci
npm audit --audit-level=high
npm run lint
npm run build
```

順に固定版のインストール、脆弱性監査、ESLint、配信用ファイルの生成を行います。
自動ユニットテストは未導入です。画面、言語切り替え、接続確認もブラウザで確認してください。

| 症状 | 確認すること |
| --- | --- |
| Node.js の違い・インストール失敗 | `node -v` と .nvmrc、ネットワーク、npm のエラーを確認。ロックファイルを削除せず、`git diff -- package.json package-lock.json` で差分を確認 |
| ポート使用中 | 他のサーバーを止めず、例えば 5175 で起動して同じ番号を開く |
| 接続失敗 | `http://127.0.0.1:28080/api/health` で UP を確認。変更した Nginx ポート、起動時のプロキシ設定、二重の /api を確認 |
| CORS エラー | 別ポートの API を直接呼ばず、同一オリジンの /api/ を開発プロキシに渡す。保護設定を緩めない |
| 翻訳キーが表示される | 両言語の JSON とキーの階層を確認。両方にない場合はキー自体が表示される |
| ESLint エラー | 指摘されたファイルと行を修正し、ルールを無効化せず再実行 |
| Docker だけ依存関係が古い | 起動元の Worktree とビルド時のロックファイルを担当者と確認 |

### FE-01 の制約と次の検討事項

- macOS では fsevents のインストールスクリプトに関する警告が出る場合があります。内容を確認せず一括承認しないでください。
- 初期 JS は約541 kB で 500 kB の警告があります。画面追加時に依存サイズを計測し、機能別の遅延読み込みを検討します。
- HealthCheckCard はアンマウント時に自動キャンセルしません。保存済みのフォームエラー文言は言語変更後の再検証が必要です。
- 本番用 Docker イメージと本番の SPA 直接アクセス検証は今後の課題です。
