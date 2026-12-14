# Tsunagu-Work フロントエンド開発ガイド

Tsunagu-Work は、本社が店舗に業務を指示し、担当者が報告し、責任者が承認する流れを支援するアプリです。

- FE-01 では開発環境、共通 UI、API クライアント、QueryClient、フォームと入力検証、日本語・韓国語対応、接続確認を整備しました。
- FE-02 ではデザインシステムと共通レイアウトを整備し、画面幅に応じた表示とキーボード操作に対応しました。

現在は PublicLayout の `/`（開発環境の動作確認）と `*`（404）のみ利用できます。
AuthLayout と AppLayout は実装済みですが、まだルーターに接続していません。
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
ブランチ名は担当 Issue に合わせます（例：`feature/70-frontend-design-system`）。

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
以下は FE-02 時点の解決済みバージョンです。宣言範囲は [package.json](package.json)、固定版は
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
| components/layout/ | 公開・認証・業務ページの共通レイアウト、ナビゲーション、ページ見出し |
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

[ルーター](src/app/router/router.jsx) に登録済みの画面は次の 2 つです。
PublicLayout は URL にパスを追加しない親ルートです。子画面は `main` 内の `Outlet` に表示されます。

```text
PublicLayout
  /   HomePage
  *   NotFoundPage
```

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

今後、PublicLayout の子ページで次のように使います。`title` は `h1`、`children` はフォームなどの本文です。
`description`（説明）と `actions`（下部の補助操作）は省略できます。
AuthLayout は表示を担当し、認証状態の管理やルートの保護は行いません。現在 `/login` も 404 になります。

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

業務ページ実装後は、AppLayout を PublicLayout と同じ階層の独立した親ルートにします。
ヘッダーや `main` が重複するため、両者を入れ子にしません。子ページにも `main` は追加しません。

次は将来のルート定義を組み立てる例です。現在のルーターには登録していません。
呼び出し側で実装済みの子ルート（`routes`）、その中のホームの絶対パス（`homePath`）、
登録済みの翻訳キー（`homeLabelKey`）を渡します。

```jsx
import { House } from "lucide-react"
import { AppLayout } from "@/components/layout/AppLayout"

export function createWorkRoute(routes, homePath, homeLabelKey) {
  const navigation = [
    { to: homePath, labelKey: homeLabelKey, icon: House, end: true },
  ]

  return {
    element: <AppLayout navigation={navigation} homeTo={homePath} />,
    children: routes,
  }
}
```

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
  画面外にはみ出さないかを調べます。未接続のレイアウトは一時的な検証環境で確認し、検証用ルートは残しません。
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
localStorage に保存するのは `tsunagu-work.language` の ja または ko だけです。
保存できない環境でも表示中のページでは切り替えられます。

1. [日本語](src/i18n/locales/ja/)と[韓国語](src/i18n/locales/ko/)の同じファイルに同じキーを追加します。
   画面は common.json、API エラーは errors.json、入力検証は validation.json です。
2. 既定の translation 名前空間で `const { t } = useTranslation()` を使います。
   例は `t("health.title")`、数値の埋め込みは `t("validation.minLength", { min: 2 })` です。
3. 両言語で変数名（例 `{{min}}`）をそろえ、画面にキーが残らないことを確認します。

FE-02 時点で各言語 72 キー、合計 144 文字列です。各言語にエラーコード 27 件と代替メッセージ 9 件を含みます。
共通レイアウトでは `layout.home`、`layout.navigation`、`layout.openMenu`、`layout.closeMenu`、
`layout.menuTitle`、`layout.skipToContent` を使います。言語切り替えはレイアウトに任せ、子ページには重ねて置きません。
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

### FE-02 の制約と次の検討事項

- macOS では fsevents のインストールスクリプトに関する警告が出る場合があります。内容を確認せず一括承認しないでください。
- 初期 JS は約 542 kB で 500 kB の警告があります。AuthLayout と AppLayout をルーターに接続した段階で再計測し、機能別の遅延読み込みを検討します。
- 権限別メニューを実装するときは、ドロワーを開いたまま権限が変わる場合の表示とフォーカスも検証します。
- 実機のタッチ操作、Safari・Firefox・VoiceOver での確認と、繰り返し実行できるフロントエンド自動テストの整備が残っています。
- HealthCheckCard はアンマウント時に自動キャンセルしません。保存済みのフォームエラー文言は言語変更後の再検証が必要です。
- 現在の Docker イメージは開発用です。本番用イメージの作成と SPA のフォールバック設定・直接アクセス検証が残っています。
