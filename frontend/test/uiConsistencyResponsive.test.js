import assert from "node:assert/strict"
import { existsSync, readdirSync, readFileSync, statSync } from "node:fs"
import { registerHooks } from "node:module"
import { test } from "node:test"
import { createElement as h } from "react"
import { renderToStaticMarkup } from "react-dom/server"
import { createMemoryRouter, RouterProvider } from "react-router"
import { createInstance } from "i18next"
import { I18nextProvider } from "react-i18next"
import { transformWithOxc } from "vite"
import { currentContextModel, tenantRoleLabelKey } from "../src/features/organization/lib/currentContext.js"
import { nativeSelectClassName } from "../src/components/ui/nativeSelect.js"
import ja from "../src/i18n/locales/ja/common.json" with { type: "json" }
import ko from "../src/i18n/locales/ko/common.json" with { type: "json" }

// #216 共通 UI の統一とレスポンシブ表示の回帰テスト。
// 実際の画面幅での表示崩れはブラウザーで確認する。ここでは崩れの原因になった構造が戻らないことを守る。
const src = new URL("../src/", import.meta.url)
const read = path => readFileSync(new URL(path, src), "utf8")

function sourceFiles(dir = src) {
  return readdirSync(dir).flatMap(name => {
    const url = new URL(name, dir)
    if (statSync(url).isDirectory()) return sourceFiles(new URL(`${name}/`, dir))
    return /\.jsx?$/.test(name) ? [url] : []
  })
}
const relative = url => url.href.slice(src.href.length)

// ---------- CurrentContextBar を SSR で描画する (通信しない) ----------
const compiled = new Map()
for (const path of ["features/organization/components/CurrentContextBar.jsx", "components/ui/button.jsx"]) {
  const url = new URL(path, src)
  const { code } = await transformWithOxc(readFileSync(url, "utf8"), path, { jsx: { runtime: "automatic" } })
  compiled.set(url.href, code)
}
const hooks = registerHooks({
  resolve(specifier, context, next) {
    if (context.parentURL?.startsWith(src.href) && (specifier.startsWith("@/") || specifier.startsWith("."))) {
      const url = specifier.startsWith("@/") ? new URL(specifier.slice(2), src) : new URL(specifier, context.parentURL)
      for (const ext of ["", ".jsx", ".js"]) {
        const candidate = new URL(url.href + ext)
        if (existsSync(candidate) && statSync(candidate).isFile()) return { shortCircuit: true, url: candidate.href }
      }
    }
    return next(specifier, context)
  },
  load(url, context, next) {
    if (compiled.has(url)) return { shortCircuit: true, format: "module", source: compiled.get(url) }
    return next(url, context)
  },
})
const { CurrentContextBar } = await import("../src/features/organization/components/CurrentContextBar.jsx")
hooks.deregister()

const i18n = createInstance()
await i18n.init({ lng: "ja", resources: { ja: { translation: ja }, ko: { translation: ko } } })

const longTenant = "株式会社つなぐワークス・ホールディングス東日本リテール事業本部（とても長い会社名）"
const longUser = "山田太郎左衛門ロングネーム확인사용자"
const user = { userId: "7", displayName: longUser, email: "a@example.test", status: "ACTIVE" }
const tenants = [{ tenantId: "10", name: longTenant, membershipId: "100", role: "HQ_ADMIN" }]
const ready = data => ({ status: "success", data, isFetching: false })

function renderBar(language) {
  const model = currentContextModel({
    user, scope: "TENANT", tenantId: "10", tenants: ready(tenants),
    branches: ready([{ id: "1", name: "新宿店", address: null, status: "ACTIVE" }]),
  })
  const router = createMemoryRouter([{ path: "*", element: h(CurrentContextBar, { context: { ...model, canRetry: false } }) }])
  try {
    return renderToStaticMarkup(h(I18nextProvider, { i18n: i18n.cloneInstance({ lng: language }) }, h(RouterProvider, { router })))
  } finally {
    router.dispose()
  }
}

function classesOf(html, text) {
  const match = new RegExp(`<span class="([^"]*)" title="${text}">${text}</span>`).exec(html)
  assert.ok(match, `${text} must be rendered in full with a title`)
  return match[1].split(/\s+/)
}

for (const [language, messages] of [["ja", ja], ["ko", ko]]) {
  test(`${language}: header context shows the whole company and user names on narrow screens`, () => {
    const html = renderBar(language)
    // 狭い画面では省略せず折り返し、広い画面だけ 1 行に省略する (title で全体を確認できる)
    const tenant = classesOf(html, longTenant)
    assert.ok(tenant.includes("wrap-anywhere") && tenant.includes("lg:truncate"))
    assert.ok(!tenant.includes("truncate"), "the company name must not be truncated on every screen size")
    const names = [...html.matchAll(new RegExp(`<span class="([^"]*)" title="${longUser}">`, "g"))]
    assert.ok(names.length >= 1)
    for (const [, classes] of names) assert.ok(!classes.split(/\s+/).includes("truncate"))
    // 会社切替・権限表示はそのまま
    assert.match(html, /href="\/tenants\/select"/)
    assert.ok(html.includes(messages.layout.context.switchTenant))
    assert.ok(html.includes(i18n.getFixedT(language)(tenantRoleLabelKey("HQ_ADMIN"))))
  })
}

// ---------- ランドマーク ----------

test("only layouts render the <main> landmark, so pages never nest it or double the padding", () => {
  const allowed = new Set([
    "components/layout/AppLayout.jsx", "components/layout/PublicLayout.jsx",
    // 認証確認中の全画面表示と、PublicLayout がスキップリンクだけを出すトップページ
    "app/router/ProtectedRoute.jsx", "pages/HomePage.jsx",
  ])
  const offenders = sourceFiles().filter(url => /<main\b/.test(readFileSync(url, "utf8")) && !allowed.has(relative(url)))
  assert.deepEqual(offenders.map(relative), [])
  for (const page of ["AssignmentListPage", "AssignmentDetailPage", "TaskDetailPage"]) {
    const source = read(`features/task/pages/${page}.jsx`)
    assert.match(source, /className="mx-auto w-full max-w-(?:5xl|3xl) space-y-6"/, page)
  }
})

// ---------- フォーム部品 ----------

test("native selects share the Input sizing and cannot widen the page with long branch names", () => {
  const classes = nativeSelectClassName.split(/\s+/)
  for (const token of ["w-full", "min-w-0", "max-w-full", "border-input", "bg-card", "text-base", "md:text-sm", "h-9", "max-md:h-11"]) {
    assert.ok(classes.includes(token), token)
  }
  // Input と同じ高さ・枠線・文字サイズ
  const input = read("components/ui/input.jsx")
  for (const token of ["h-9", "max-md:h-11", "border-input", "text-base", "md:text-sm"]) assert.ok(input.includes(token), token)

  // 翻訳の言語選択 (#215 のコンパクト表示) 以外の <select> は共通スタイルを使う
  const translation = new Set([
    "components/ui/nativeSelect.js",
    "features/community/components/TranslatableContent.jsx",
    "features/reports/components/ReportTranslation.jsx",
    "features/task/components/TaskTranslation.jsx",
  ])
  const selects = sourceFiles().filter(url => /<select\b/.test(readFileSync(url, "utf8")) && !translation.has(relative(url)))
  assert.ok(selects.length >= 8)
  for (const url of selects) {
    const source = readFileSync(url, "utf8")
    // 開始タグの属性に "=>" が含まれるため、最初の <option までを開始タグとして扱う
    for (const [element] of source.matchAll(/<select\b[\s\S]*?(?=<option)/g)) {
      assert.match(element, /className=\{(?:nativeSelectClassName|selectClassName|`\$\{nativeSelectClassName\}[^`]*`)\}/, `${relative(url)}: ${element.slice(0, 80)}`)
    }
    if (source.includes("selectClassName =")) assert.match(source, /selectClassName = nativeSelectClassName/, relative(url))
  }
})

test("filter containers next to long branch names can shrink", () => {
  const invitations = read("features/organization/pages/InvitationManagePage.jsx")
  for (const id of ["invitation-status-filter", "invitation-branch-filter"]) {
    const before = invitations.slice(0, invitations.indexOf(`htmlFor="${id}"`))
    assert.match(before.slice(before.lastIndexOf("<div")), /<div className="grid min-w-0 gap-2">/, id)
  }
  assert.match(read("features/organization/pages/MembershipListPage.jsx"), /<div className="grid min-w-0 max-w-xs gap-2">/)
  assert.match(read("features/reports/components/ReportReviewQueue.jsx"), /<label className="min-w-0 flex-1 basis-48 space-y-1">/)
})

// ---------- 一覧カード ----------

test("assignment cards stack the detail action under the title on phones and keep the same link", () => {
  const source = read("features/task/pages/AssignmentListPage.jsx")
  assert.match(source, /className="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between"/)
  assert.match(source, /<Button asChild variant="outline" className="self-start">\s*<Link to=\{`\/assignments\/\$\{assignment\.id\}`\}>/)
})

test("invitation cards move the status badge below a long e-mail address instead of squeezing it", () => {
  const source = read("features/organization/pages/InvitationManagePage.jsx")
  const card = source.slice(source.indexOf("{invitation.email}") - 400, source.indexOf("{invitation.email}") + 200)
  assert.match(card, /flex min-w-0 flex-1 flex-wrap items-start justify-between/)
  assert.match(card, /<h2 className="min-w-0 grow basis-48 font-semibold wrap-anywhere">/)
  assert.match(card, /<StatusBadge domain="invitation" status=\{displayStatus\} \/>/)
})
