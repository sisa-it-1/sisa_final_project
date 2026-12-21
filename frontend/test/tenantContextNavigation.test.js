import assert from "node:assert/strict"
import { existsSync, readFileSync } from "node:fs"
import { registerHooks } from "node:module"
import { test } from "node:test"
import { createElement as h } from "react"
import { renderToStaticMarkup } from "react-dom/server"
import { createMemoryRouter, RouterProvider } from "react-router"
import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { createInstance } from "i18next"
import { I18nextProvider } from "react-i18next"
import { transformWithOxc } from "vite"
import * as tokens from "../src/features/auth/lib/accessToken.js"
import { filterNavigation, navigationAccess } from "../src/components/layout/navigationAccess.js"
import { currentContextModel, tenantRoleLabelKey } from "../src/features/organization/lib/currentContext.js"
import { myTenantsQueryOptions } from "../src/features/organization/api/myTenantsQuery.js"
import { activeBranchOptions } from "../src/features/organization/api/organizationQueries.js"
import ja from "../src/i18n/locales/ja/common.json" with { type: "json" }
import ko from "../src/i18n/locales/ko/common.json" with { type: "json" }
import jaErrors from "../src/i18n/locales/ja/errors.json" with { type: "json" }
import koErrors from "../src/i18n/locales/ko/errors.json" with { type: "json" }

const src = new URL("../src/", import.meta.url)
const read = path => readFileSync(new URL(path, src), "utf8")

// 実際の Router のメニュー定義を読み、テスト用に別の一覧を作らない
const routerSource = read("app/router/router.jsx")
const navigationBlock = routerSource.slice(routerSource.indexOf("const navigation = ["), routerSource.indexOf("\n]\n"))
const routerNavigation = [...navigationBlock.matchAll(/\{\s*to: "([^"]+)",\s*labelKey: "([\w.]+)",[^}]*\}/g)]
  .map(([entry, to, labelKey]) => ({ to, labelKey, ...(/end: true/.test(entry) ? { end: true } : {}) }))
const allPaths = routerNavigation.map(item => item.to)

// --- SSR 用に必要な JSX だけを変換する (Vite サーバーは使わない) ---
const compiled = new Map()
for (const path of [
  "components/layout/AppLayout.jsx", "components/layout/AppHeader.jsx", "components/layout/AppSidebar.jsx",
  "components/layout/AppNavigation.jsx", "components/layout/MobileNavigation.jsx", "components/layout/BrandLogo.jsx",
  "components/layout/PageHeader.jsx", "components/common/LanguageSwitcher.jsx", "components/common/EmptyState.jsx",
  "components/common/ErrorState.jsx", "components/common/LoadingState.jsx", "components/ui/button.jsx",
  "features/auth/components/LogoutButton.jsx", "features/auth/context/AuthProvider.jsx",
  "features/organization/components/CurrentContextBar.jsx", "features/organization/pages/TenantSelectPage.jsx",
]) {
  const url = new URL(path, src)
  const { code } = await transformWithOxc(readFileSync(url, "utf8"), path, { jsx: { runtime: "automatic" } })
  compiled.set(url.href, code)
}
const requests = []
const hooks = registerHooks({
  resolve(specifier, context, next) {
    if (context.parentURL?.startsWith(src.href) && specifier === "@/i18n") {
      return { shortCircuit: true, url: 'data:text/javascript,export const languages = ["ja", "ko"]' }
    }
    // 共通レイアウトの SSR では通信しない。呼ばれたら記録して失敗させる
    if (context.parentURL?.startsWith(src.href) && specifier === "@/api/protectedApi") {
      return { shortCircuit: true, url: "data:text/javascript,export const protectedApi = { get: (path) => { globalThis.__contextRequests.push(path); return new Promise(() => {}) } }" }
    }
    if (context.parentURL?.startsWith(src.href) && (specifier.startsWith("@/") || specifier.startsWith("."))) {
      const url = specifier.startsWith("@/") ? new URL(specifier.slice(2), src) : new URL(specifier, context.parentURL)
      for (const ext of [".jsx", ".js"]) {
        if (existsSync(new URL(url.href + ext))) return { shortCircuit: true, url: url.href + ext }
      }
    }
    return next(specifier, context)
  },
  load(url, context, next) {
    if (compiled.has(url)) return { shortCircuit: true, format: "module", source: compiled.get(url) }
    return next(url, context)
  },
})
globalThis.__contextRequests = requests
const { AppLayout } = await import("../src/components/layout/AppLayout.jsx")
const { AppNavigation } = await import("../src/components/layout/AppNavigation.jsx")
const { AuthProvider } = await import("../src/features/auth/context/AuthProvider.jsx")
const { CurrentContextBar } = await import("../src/features/organization/components/CurrentContextBar.jsx")
const { default: TenantSelectPage } = await import("../src/features/organization/pages/TenantSelectPage.jsx")
hooks.deregister()

const i18n = createInstance()
await i18n.init({ lng: "ja", resources: {
  ja: { translation: { ...ja, errors: jaErrors } },
  ko: { translation: { ...ko, errors: koErrors } },
} })

const userA = { userId: "7", displayName: "佐藤 健一", email: "a@example.test", status: "ACTIVE" }
const userB = { userId: "8", displayName: "김 민수", email: "b@example.test", status: "ACTIVE" }
const tenants = [
  { tenantId: "10", name: "株式会社みらいダイニング", membershipId: "100", role: "HQ_ADMIN" },
  { tenantId: "20", name: "주식회사 서울푸드", membershipId: "200", role: "MEMBER" },
]
const branchesOf = { 10: [{ name: "新宿店" }, { name: "渋谷店" }, { name: "池袋店" }], 20: [{ name: "강남점" }, { name: "홍대점" }] }
const ready = data => ({ status: "success", data, isFetching: false })
const pending = { status: "pending", data: undefined, isFetching: true }
const failed = { status: "error", data: undefined, error: { status: 500 }, isFetching: false }

function withToken(t) {
  const token = tokens.createAccessToken({ accessToken: "test.access.value", tokenType: "Bearer", expiresIn: 60 }, Date.now())
  tokens.setAccessToken(token)
  t.after(tokens.clearAccessToken)
  return token.expiresAt
}

function seededClient({ user = userA, tenantList = tenants, branchTenants = [] } = {}) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  if (tenantList) client.setQueryData(myTenantsQueryOptions(null, user.userId).queryKey, tenantList)
  for (const tenantId of branchTenants) {
    client.setQueryData(activeBranchOptions(null, { userId: user.userId, tenantId }).queryKey,
      branchesOf[tenantId].map((branch, index) => ({ id: String(index + 1), address: null, status: "ACTIVE", ...branch })))
  }
  return client
}

function renderApp({ snapshot, client, pathname = "/app", language = "ja", page = h("p", null, "page") }) {
  const owner = { getSnapshot: () => snapshot, subscribe: () => () => {}, actions: { selectTenant: async () => {} } }
  const router = createMemoryRouter([{ element: h(AppLayout, { navigation: routerNavigation, homeTo: "/app" }),
    children: [{ path: "*", element: page }] }], { initialEntries: [pathname] })
  try {
    return renderToStaticMarkup(h(I18nextProvider, { i18n: i18n.cloneInstance({ lng: language }) },
      h(QueryClientProvider, { client }, h(AuthProvider, { owner }, h(RouterProvider, { router })))))
  } finally {
    router.dispose()
  }
}

function sidebarLinks(html) {
  const aside = html.slice(html.indexOf("<aside"), html.indexOf("</aside>"))
  return [...aside.matchAll(/href="([^"]+)"/g)].map(([, href]) => href)
}

function header(html) {
  return html.slice(html.indexOf("<header"), html.indexOf("</header>"))
}

// ---------- 現在のコンテキストのモデル ----------

test("the router menu list is read from the real navigation definition", () => {
  assert.deepEqual(allPaths, ["/app", "/dashboard", "/app/reports", "/tasks", "/assignments", "/notifications",
    "/community", "/tenants/select", "/organization/branches", "/organization/members",
    "/organization/invitations", "/organization/settings"])
})

test("HQ_ADMIN context shows the company, role and managed branches without claiming membership", () => {
  const model = currentContextModel({ user: userA, scope: "TENANT", tenantId: "10", tenants: ready(tenants),
    branches: ready(branchesOf[10]) })
  assert.equal(model.userName, "佐藤 健一")
  assert.deepEqual(model.tenant, { state: "ready", name: "株式会社みらいダイニング", role: "HQ_ADMIN" })
  assert.equal(model.branches.coverage, "managed")
  assert.deepEqual(model.branches.names, ["新宿店", "渋谷店", "池袋店"])
  assert.equal(model.tenantRole, "HQ_ADMIN")
})

test("MEMBER context keeps the company role and treats branch roles as unknown", () => {
  const model = currentContextModel({ user: userA, scope: "TENANT", tenantId: "20", tenants: ready(tenants),
    branches: ready(branchesOf[20]) })
  assert.deepEqual(model.tenant, { state: "ready", name: "주식회사 서울푸드", role: "MEMBER" })
  assert.equal(model.branches.coverage, "member")
  assert.equal(model.tenantRole, "MEMBER")
  // /tenants/me と /branches には店舗権限が無い。モデルにも推測した店舗権限を持たせない
  assert.doesNotMatch(JSON.stringify(model), /MANAGER|STAFF/)
})

test("no tenant is shown in the account scope, even when an earlier company is cached", () => {
  for (const scope of ["ACCOUNT", undefined]) {
    const model = currentContextModel({ user: userA, scope, tenantId: null, tenants: ready(tenants), branches: ready(branchesOf[10]) })
    assert.equal(model.tenantSelected, false)
    assert.deepEqual(model.tenant, { state: "none", name: null, role: null })
    assert.deepEqual(model.branches.names, [])
    assert.equal(model.tenantRole, null)
  }
})

test("a selected company missing from /tenants/me is never replaced by the first company", () => {
  const model = currentContextModel({ user: userA, scope: "TENANT", tenantId: "99", tenants: ready(tenants), branches: ready([]) })
  assert.deepEqual(model.tenant, { state: "missing", name: null, role: null })
  assert.equal(model.tenantRole, null)
  assert.equal(model.branches.state, "idle")
})

test("loading and failure states do not confirm a role", () => {
  for (const [query, state] of [[pending, "loading"], [failed, "error"], [{ ...failed, isFetching: true }, "loading"]]) {
    const model = currentContextModel({ user: userA, scope: "TENANT", tenantId: "10", tenants: query, branches: pending })
    assert.equal(model.tenant.state, state)
    assert.equal(model.tenantRole, null)
    assert.equal(model.branches.state, "idle")
  }
  const branchFailure = currentContextModel({ user: userA, scope: "TENANT", tenantId: "20", tenants: ready(tenants), branches: failed })
  assert.equal(branchFailure.tenant.state, "ready")
  assert.deepEqual(branchFailure.branches, { state: "error", coverage: "member", names: [] })
})

test("an unknown company role is shown as unconfirmed and enum names are not used as labels", () => {
  const model = currentContextModel({ user: userA, scope: "TENANT", tenantId: "10",
    tenants: ready([{ ...tenants[0], role: "OWNER" }]), branches: ready([]) })
  assert.equal(model.tenant.role, null)
  assert.equal(tenantRoleLabelKey(null), "layout.context.role.unknown")
  assert.equal(tenantRoleLabelKey("HQ_ADMIN"), "layout.context.role.HQ_ADMIN")
  assert.equal(tenantRoleLabelKey("MEMBER"), "layout.context.role.MEMBER")
  assert.equal(tenantRoleLabelKey("STAFF"), "layout.context.role.unknown")
})

// ---------- 権限別ナビゲーション ----------

const visible = access => filterNavigation(routerNavigation, access).map(item => item.to)

test("HQ_ADMIN sees every menu, including task management", () => {
  assert.deepEqual(visible({ tenantSelected: true, tenantRole: "HQ_ADMIN" }), allPaths)
})

test("MEMBER keeps reports, staff, invitations and settings; only HQ-only task management is hidden", () => {
  const paths = visible({ tenantSelected: true, tenantRole: "MEMBER" })
  assert.deepEqual(paths, allPaths.filter(path => path !== "/tasks"))
  for (const path of ["/app/reports", "/assignments", "/organization/members", "/organization/invitations",
    "/organization/settings", "/organization/branches", "/community", "/dashboard", "/notifications"]) {
    assert.ok(paths.includes(path), path)
  }
})

test("while the company role is loading or failed, HQ-only menus are not shown and other menus stay", () => {
  const paths = visible({ tenantSelected: true, tenantRole: null })
  assert.ok(!paths.includes("/tasks"))
  assert.deepEqual(paths, allPaths.filter(path => path !== "/tasks"))
})

test("without a selected company only account menus remain", () => {
  assert.deepEqual(visible({ tenantSelected: false, tenantRole: null }), ["/app", "/tenants/select"])
  // 古い権限が残っていても会社未選択なら会社メニューを出さない
  assert.deepEqual(visible({ tenantSelected: false, tenantRole: "HQ_ADMIN" }), ["/app", "/tenants/select"])
})

test("navigation access is declared only from confirmed backend contracts", () => {
  assert.deepEqual(navigationAccess("/tasks"), { tenant: true, tenantRole: "HQ_ADMIN" })
  for (const path of ["/organization/members", "/organization/invitations", "/app/reports"]) {
    assert.deepEqual(navigationAccess(path), { tenant: true, tenantRole: null }, path)
  }
  // 店舗権限 (MANAGER / STAFF) を根拠にする判定は既存 API から得られないので存在しない
  assert.doesNotMatch(read("components/layout/navigationAccess.js"), /"MANAGER"|"STAFF"|localStorage|sessionStorage/)
})

test("desktop and mobile menus receive the same filtered list", () => {
  const layout = read("components/layout/AppLayout.jsx")
  assert.match(layout, /const navigation = filterNavigation\(allNavigation, context\)/)
  assert.match(layout, /<AppSidebar brand=\{brand\} navigation=\{navigation\} \/>/)
  assert.match(layout, /<AppHeader brand=\{brand\} navigation=\{navigation\} context=\{context\} \/>/)
  assert.match(read("components/layout/AppHeader.jsx"), /<MobileNavigation navigation=\{navigation\} \/>/)
})

// ---------- 現在ページの強調 ----------

function activeLinks(pathname) {
  const router = createMemoryRouter([{ path: "*", element: h(AppNavigation, { navigation: routerNavigation }) }],
    { initialEntries: [pathname] })
  try {
    const html = renderToStaticMarkup(h(I18nextProvider, { i18n }, h(RouterProvider, { router })))
    return [...html.matchAll(/<a [^>]*>/g)].map(([tag]) => tag)
      .filter(tag => tag.includes('aria-current="page"')).map(tag => tag.match(/href="([^"]+)"/)[1])
  } finally {
    router.dispose()
  }
}

for (const [pathname, expected] of [
  ["/app", ["/app"]],
  ["/app/reports", ["/app/reports"]],
  ["/dashboard", ["/dashboard"]],
  ["/tasks", ["/tasks"]],
  ["/tasks/new", ["/tasks"]],
  ["/tasks/42", ["/tasks"]],
  ["/assignments", ["/assignments"]],
  ["/assignments/5", ["/assignments"]],
  ["/community/boards/3", ["/community"]],
  ["/community/boards/3/posts/new", ["/community"]],
  ["/community/posts/9", ["/community"]],
  ["/community/posts/9/edit", ["/community"]],
  ["/organization/branches", ["/organization/branches"]],
  ["/organization/branches/new", ["/organization/branches"]],
  ["/organization/branches/2", ["/organization/branches"]],
  ["/organization/branches/2/edit", ["/organization/branches"]],
  ["/organization/members", ["/organization/members"]],
  ["/organization/members/4/edit", ["/organization/members"]],
  ["/organization/invitations", ["/organization/invitations"]],
  ["/organization/settings", ["/organization/settings"]],
  ["/tenants/select", ["/tenants/select"]],
  ["/tenants/new", []],
]) {
  test(`only the related menu is current on ${pathname}`, () => {
    assert.deepEqual(activeLinks(pathname), expected)
  })
}

test("the existing routes stay unchanged", () => {
  for (const path of ["tasks/:taskId", "tasks/new", "assignments/:assignmentId", "app/reports", "community/boards/:boardId",
    "community/posts/:postId", "organization/branches/:branchId", "organization/members/:membershipId/edit"]) {
    assert.ok(routerSource.includes(`path: "${path}"`), path)
  }
})

// ---------- 共通レイアウト (SSR) ----------

test("HQ_ADMIN layout shows company, role, user and the switch link without requests", t => {
  requests.length = 0
  const expiresAt = withToken(t)
  const html = renderApp({ snapshot: { status: "authenticated", user: userA, scope: "TENANT", tenantId: "10", expiresAt },
    client: seededClient({ branchTenants: ["10"] }) })
  const top = header(html)
  for (const text of ["株式会社みらいダイニング", ja.layout.context.currentTenant, ja.layout.context.role.HQ_ADMIN,
    "佐藤 健一", ja.layout.context.switchTenant, "管理対象 全3店舗"]) assert.ok(top.includes(text), text)
  assert.match(top, /href="\/tenants\/select"/)
  assert.ok(!top.includes("HQ_ADMIN"))
  assert.ok(sidebarLinks(html).includes("/tasks"))
  assert.deepEqual(requests, [])
})

test("MEMBER layout shows the company role, member branches and hides only task management", t => {
  const expiresAt = withToken(t)
  const html = renderApp({ snapshot: { status: "authenticated", user: userA, scope: "TENANT", tenantId: "20", expiresAt },
    client: seededClient({ branchTenants: ["20"] }), language: "ko" })
  const top = header(html)
  for (const text of ["주식회사 서울푸드", ko.layout.context.role.MEMBER, "소속 지점 2곳", ko.layout.context.switchTenant]) {
    assert.ok(top.includes(text), text)
  }
  assert.ok(!top.includes(ko.organization.members.branchRole.STAFF))
  assert.ok(!top.includes("MEMBER"))
  const links = sidebarLinks(html)
  assert.ok(!links.includes("/tasks"))
  for (const path of ["/app/reports", "/organization/members", "/organization/invitations"]) assert.ok(links.includes(path), path)
})

test("account scope shows 'no company' and account menus only", t => {
  const expiresAt = withToken(t)
  const html = renderApp({ snapshot: { status: "authenticated", user: userA, scope: "ACCOUNT", tenantId: null, expiresAt },
    client: seededClient({ branchTenants: ["10"] }) })
  const top = header(html)
  assert.ok(top.includes(ja.layout.context.noTenant) && top.includes(ja.layout.context.selectTenant))
  for (const name of tenants.map(tenant => tenant.name).concat(branchesOf[10].map(branch => branch.name))) {
    assert.ok(!html.includes(name), name)
  }
  // 先頭はブランドロゴのホームリンク (/app)
  assert.deepEqual(sidebarLinks(html), ["/app", "/app", "/tenants/select"])
})

test("while the company is loading, the role and HQ-only menu are not shown", t => {
  const expiresAt = withToken(t)
  const html = renderApp({ snapshot: { status: "authenticated", user: userA, scope: "TENANT", tenantId: "10", expiresAt },
    client: seededClient({ tenantList: null }) })
  const top = header(html)
  assert.ok(top.includes(ja.layout.context.loading))
  assert.ok(!top.includes(ja.layout.context.role.HQ_ADMIN))
  assert.ok(!sidebarLinks(html).includes("/tasks"))
  assert.ok(sidebarLinks(html).includes("/organization/settings"))
})

test("company switch A -> B -> A only shows data cached for the confirmed tenant", t => {
  const expiresAt = withToken(t)
  // B の店舗はまだ届いていない。A の応答だけがキャッシュにある状態 (遅れて届いた A の応答を想定)
  const client = seededClient({ branchTenants: ["10"] })
  const asB = header(renderApp({ snapshot: { status: "authenticated", user: userA, scope: "TENANT", tenantId: "20", expiresAt }, client }))
  assert.ok(asB.includes("주식회사 서울푸드"))
  assert.ok(!asB.includes("株式会社みらいダイニング"))
  for (const branch of branchesOf[10]) assert.ok(!asB.includes(branch.name), branch.name)
  assert.ok(asB.includes(ja.layout.context.branchesLoading))

  client.setQueryData(activeBranchOptions(null, { userId: userA.userId, tenantId: "20" }).queryKey,
    branchesOf[20].map((branch, index) => ({ id: String(index + 1), address: null, status: "ACTIVE", ...branch })))
  const backToA = header(renderApp({ snapshot: { status: "authenticated", user: userA, scope: "TENANT", tenantId: "10", expiresAt }, client }))
  assert.ok(backToA.includes("株式会社みらいダイニング") && backToA.includes("管理対象 全3店舗"))
  assert.ok(!backToA.includes("주식회사 서울푸드") && !backToA.includes("소속 지점 2곳"))
})

test("another account never sees the previous user's companies", t => {
  const expiresAt = withToken(t)
  const client = seededClient({ branchTenants: ["10"] })
  const html = renderApp({ snapshot: { status: "authenticated", user: userB, scope: "TENANT", tenantId: "10", expiresAt }, client })
  const top = header(html)
  assert.ok(top.includes("김 민수") && !top.includes("佐藤 健一"))
  assert.ok(!top.includes("株式会社みらいダイニング"))
  assert.ok(top.includes(ja.layout.context.loading))
})

test("layout context queries reuse the existing keys scoped by user and tenant", () => {
  const hook = read("features/organization/hooks/useCurrentContext.js")
  assert.match(hook, /myTenantsQueryOptions\(protectedApi, userId\)/)
  assert.match(hook, /activeBranchOptions\(protectedApi, context\)/)
  assert.doesNotMatch(hook, /queryKey:|invalidateQueries|removeQueries|\.clear\(|localStorage|sessionStorage|\/memberships/)
  assert.deepEqual(myTenantsQueryOptions(null, "7").queryKey, ["organization", "myTenants", "7"])
  assert.deepEqual(activeBranchOptions(null, { userId: "7", tenantId: "10" }).queryKey, ["organization", "branchOptions", "7", "10"])
  assert.equal(activeBranchOptions(null, { userId: "7", tenantId: null }).enabled, false)
  // 会社・ユーザーの変更時のキャッシュ破棄は既存の認証オーナーが担う
  assert.match(read("features/auth/lib/authOwner.js"),
    /previous\.scope !== next\.scope \|\| previous\.tenantId !== next\.tenantId\) \{\s*queryClient\.clear\(\)/)
})

// ---------- CurrentContextBar の表示 ----------

function renderBar(context, language = "ja") {
  const router = createMemoryRouter([{ path: "*", element: h(CurrentContextBar, { context }) }])
  try {
    return renderToStaticMarkup(h(I18nextProvider, { i18n: i18n.cloneInstance({ lng: language }) }, h(RouterProvider, { router })))
  } finally {
    router.dispose()
  }
}

test("context failures offer a retry and keep the switch link usable", () => {
  const base = currentContextModel({ user: userA, scope: "TENANT", tenantId: "10", tenants: failed, branches: pending })
  const html = renderBar({ ...base, canRetry: true, retry() {} })
  assert.ok(html.includes(ja.layout.context.tenantError) && html.includes(ja.common.retry))
  assert.match(html, /href="\/tenants\/select"/)
  const noRetry = renderBar({ ...base, canRetry: false, retry() {} })
  assert.ok(!noRetry.includes(ja.common.retry))
  const missing = renderBar({ ...currentContextModel({ user: userA, scope: "TENANT", tenantId: "99", tenants: ready(tenants) }), canRetry: false })
  assert.ok(missing.includes(ja.layout.context.tenantMissing))
  for (const tenant of tenants) assert.ok(!missing.includes(tenant.name))
})

test("member branch states cover none, many and failure", () => {
  const member = branches => currentContextModel({ user: userA, scope: "TENANT", tenantId: "20", tenants: ready(tenants), branches })
  assert.ok(renderBar(member(ready([])), "ko").includes(ko.layout.context.branchesNone))
  const many = renderBar(member(ready(branchesOf[20])), "ko")
  assert.ok(many.includes("소속 지점 2곳"))
  assert.match(many, new RegExp(`aria-label="소속 지점 2곳 — ${ko.layout.context.showBranches}"`))
  assert.match(many, /aria-haspopup="dialog"/)
  assert.ok(renderBar({ ...member(failed), canRetry: true, retry() {} }, "ko").includes(ko.layout.context.branchesError))
})

test("Japanese and Korean labels change while names stay as written", () => {
  const model = currentContextModel({ user: userA, scope: "TENANT", tenantId: "10", tenants: ready(tenants), branches: ready(branchesOf[10]) })
  const jaHtml = renderBar(model, "ja")
  const koHtml = renderBar(model, "ko")
  for (const html of [jaHtml, koHtml]) assert.ok(html.includes("株式会社みらいダイニング") && html.includes("佐藤 健一"))
  assert.ok(jaHtml.includes(ja.layout.context.role.HQ_ADMIN) && koHtml.includes(ko.layout.context.role.HQ_ADMIN))
  assert.ok(jaHtml.includes(ja.layout.context.switchTenant) && koHtml.includes(ko.layout.context.switchTenant))
})

test("context translations exist in both languages with identical keys and variables", () => {
  const flat = (object, prefix = "") => Object.entries(object).flatMap(([key, value]) =>
    value && typeof value === "object" ? flat(value, `${prefix}${key}.`) : [[`${prefix}${key}`, value]])
  const jaEntries = new Map(flat(ja.layout.context))
  const koEntries = new Map(flat(ko.layout.context))
  assert.deepEqual([...jaEntries.keys()].sort(), [...koEntries.keys()].sort())
  for (const [key, value] of jaEntries) {
    const vars = text => [...text.matchAll(/\{\{(\w+)\}\}/g)].map(([, name]) => name).sort()
    assert.deepEqual(vars(value), vars(koEntries.get(key)), key)
  }
  // MEMBER を店舗の STAFF として翻訳しない
  assert.notEqual(ja.layout.context.role.MEMBER, ja.organization.members.branchRole.STAFF)
  assert.notEqual(ko.layout.context.role.MEMBER, ko.organization.members.branchRole.STAFF)
  assert.ok(ja.organization.tenants.switching && ko.organization.tenants.switching)
})

// ---------- 会社選択画面 ----------

function renderSelect({ snapshot, client, language = "ja" }) {
  const owner = { getSnapshot: () => snapshot, subscribe: () => () => {}, actions: { selectTenant: async () => {} } }
  const router = createMemoryRouter([{ path: "*", element: h(TenantSelectPage) }], { initialEntries: ["/tenants/select"] })
  try {
    return renderToStaticMarkup(h(I18nextProvider, { i18n: i18n.cloneInstance({ lng: language }) },
      h(QueryClientProvider, { client }, h(AuthProvider, { owner }, h(RouterProvider, { router })))))
  } finally {
    router.dispose()
  }
}

test("the company select page marks only the confirmed current company and shows each role", t => {
  const expiresAt = withToken(t)
  const html = renderSelect({ snapshot: { status: "authenticated", user: userA, scope: "TENANT", tenantId: "20", expiresAt },
    client: seededClient() })
  const cards = html.split("<li").slice(1)
  assert.equal(cards.length, 2)
  const [first, second] = cards
  assert.ok(!first.includes('aria-current') && first.includes(ja.layout.context.role.HQ_ADMIN))
  assert.ok(second.includes('aria-current="true"') && second.includes(ja.layout.context.currentTenant))
  assert.ok(second.includes(ja.layout.context.role.MEMBER))
  assert.match(second, /<button[^>]*disabled=""/)
  assert.doesNotMatch(first, /<button[^>]*disabled=""/)
  assert.ok(!html.includes("HQ_ADMIN<") && !html.includes("MEMBER<"))
})

test("no company card is current in the account scope", t => {
  const expiresAt = withToken(t)
  const html = renderSelect({ snapshot: { status: "authenticated", user: userA, scope: "ACCOUNT", tenantId: null, expiresAt },
    client: seededClient() })
  assert.ok(!html.includes("aria-current"))
})

test("company switching keeps the existing selectTenant flow and confirms success from auth state", () => {
  const page = read("features/organization/pages/TenantSelectPage.jsx")
  assert.match(page, /await selectTenant\(id\)/)
  assert.match(page, /disabled=\{selected \|\| selectingId !== null\}/)
  assert.match(page, /failure\.kind === "busy" \? "organization\.tenants\.selectionBusy"/)
  // 成功表示は認証側の scope と tenantId が切替先と一致したときだけ
  assert.match(page, /scope === "TENANT" && switchedTo !== null && tenantId === switchedTo/)
  assert.doesNotMatch(page, /protectedApi\.(post|put|patch)|tenant-context|localStorage|sessionStorage/)
})
