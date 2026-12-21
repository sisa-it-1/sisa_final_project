import assert from "node:assert/strict"
import { existsSync, readdirSync, readFileSync } from "node:fs"
import { registerHooks } from "node:module"
import { describe, test } from "node:test"
import { onlineManager, QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { createElement as h } from "react"
import { renderToStaticMarkup } from "react-dom/server"
import { MemoryRouter, Outlet, Route, Routes } from "react-router"
import { I18nextProvider } from "react-i18next"
import { transformWithOxc } from "vite"
import jaDashboard from "../src/i18n/locales/ja/dashboard.json" with { type: "json" }
import koDashboard from "../src/i18n/locales/ko/dashboard.json" with { type: "json" }
import jaCommon from "../src/i18n/locales/ja/common.json" with { type: "json" }
import koCommon from "../src/i18n/locales/ko/common.json" with { type: "json" }
import {
  DASHBOARD_FIELD_STATUS, formatFetchedAt, statusShares, summarizeDashboard, weightedCompletionRate,
} from "../src/features/dashboard/lib/dashboardSummary.js"
import { dashboardBranchLinks } from "../src/features/dashboard/lib/dashboardLinks.js"
import { dashboardQueryScope } from "../src/features/dashboard/lib/dashboardQueryScope.js"
import { createDashboardApi, DASHBOARD_STATUS_FIELDS } from "../src/features/dashboard/lib/dashboardApiContract.js"
import {
  assignmentListPath, assignmentListSearch, INITIAL_TASK_LIST, parseAssignmentListSearch, selectTaskBranch,
  selectTaskStatus, taskListParams,
} from "../src/features/task/lib/taskListState.js"
import { createTaskApi } from "../src/features/task/lib/taskApiContract.js"
import { taskQueryScope } from "../src/features/task/lib/taskQueryScope.js"
import { parseReviewBranchParam, REVIEW_BRANCH_PARAM, reviewQueuePath } from "../src/features/reports/lib/reportAssignmentFlow.js"
import { reportQueryScope } from "../src/features/reports/lib/reportQueryScope.js"
import { activeBranchOptions } from "../src/features/organization/api/organizationQueries.js"
import { myTenantsQueryOptions } from "../src/features/organization/api/myTenantsQuery.js"
import { statusBadgeModel } from "../src/lib/workStatus.js"

globalThis.document = { documentElement: {} }
Object.defineProperty(globalThis, "localStorage", {
  configurable: true,
  value: { getItem: () => null, setItem: () => {} },
})
onlineManager.setOnline(false)
const { default: i18n, i18nReady } = await import("../src/i18n/index.js")
await i18nReady

// assignmentReportUx.test.js と同じ方法で JSX を Node のサーバーレンダラー向けに変換する
const src = new URL("../src/", import.meta.url)
const compiled = new Map(await Promise.all(
  readdirSync(src, { recursive: true }).filter(path => path.endsWith(".jsx")).map(async path => {
    const url = new URL(path, src)
    const { code } = await transformWithOxc(readFileSync(url, "utf8"), path, { jsx: { runtime: "automatic" } })
    return [url.href, code]
  }),
))
const hooks = registerHooks({
  resolve(specifier, context, next) {
    if (context.parentURL?.startsWith(src.href) && /^(?:@\/|\.)/.test(specifier)) {
      const url = specifier.startsWith("@/") ? new URL(specifier.slice(2), src) : new URL(specifier, context.parentURL)
      if (specifier.startsWith("@/") && /\.jsx?$/.test(url.pathname)) return { shortCircuit: true, url: url.href }
      for (const ext of [".jsx", ".js"]) {
        if (existsSync(new URL(url.href + ext))) return { shortCircuit: true, url: url.href + ext }
      }
    }
    return next(specifier, context)
  },
  load(url, context, next) {
    if (compiled.has(url)) return { shortCircuit: true, format: "module", source: compiled.get(url) }
    if (url === new URL("app/providers/authOwner.js", src).href) {
      const source = readFileSync(new URL(url), "utf8").replace("import.meta.env.AUTH_ORIGIN", "null")
      return { shortCircuit: true, format: "module", source }
    }
    return next(url, context)
  },
})
const [{ default: DashboardPage }, { default: AssignmentListPage }, { default: ReportReviewQueue }, { default: ReportPage }] =
  await Promise.all([
    import("../src/features/dashboard/pages/DashboardPage.jsx"),
    import("../src/features/task/pages/AssignmentListPage.jsx"),
    import("../src/features/reports/components/ReportReviewQueue.jsx"),
    import("../src/pages/ReportPage.jsx"),
  ])
hooks.deregister()

const read = path => readFileSync(new URL(`../src/${path}`, import.meta.url), "utf8")
const context = { userId: "3", tenantId: "7" }
const dashboardKey = ctx => dashboardQueryScope(ctx).key
const branchKey = ctx => activeBranchOptions(null, ctx).queryKey
const myTenantsKey = userId => myTenantsQueryOptions(null, userId).queryKey

function render(element, { path = "/", routePath = path.split("?")[0], seed = () => {}, outlet = context } = {}) {
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } })
  seed(client)
  const routes = h(Routes, null, h(Route, { element: h(Outlet, { context: outlet }) }, h(Route, { path: routePath, element })))
  return renderToStaticMarkup(h(I18nextProvider, { i18n },
    h(QueryClientProvider, { client }, h(MemoryRouter, { initialEntries: [path] }, routes))))
}

function seedError(client, queryKey, status) {
  const query = client.getQueryCache().build(client, { queryKey })
  query.setState({ status: "error", error: Object.assign(new Error("failed"), { status }), fetchStatus: "idle" })
}

function branchRow(branchId, branchName, counts) {
  const [assignedCount, inReviewCount, approvedCount, rejectedCount, cancelledCount] = counts
  const totalCount = counts.reduce((sum, value) => sum + value, 0)
  const denominator = totalCount - cancelledCount
  return {
    branchId, branchName, totalCount, assignedCount, inReviewCount, approvedCount, rejectedCount, cancelledCount,
    completionRate: denominator === 0 ? 0 : weightedCompletionRate(approvedCount, totalCount, cancelledCount),
  }
}

// 新宿店: 10 件中 9 件承認（90%）、渋谷店: 1 件中 0 件（0%）。単純平均は 45%、件数加重は 9/11 = 81.82%
const shinjuku = branchRow("21", "新宿店", [0, 0, 9, 1, 0])
const shibuya = branchRow("22", "渋谷店", [0, 1, 0, 0, 0])
const ueno = branchRow("31", "上野店", [2, 0, 1, 0, 0])

const seedRole = (client, role, { userId = "3", tenantId = "7" } = {}) => client.setQueryData(myTenantsKey(userId), [
  { tenantId, name: "会社", membershipId: "50", role },
])

describe("全体の集計（純粋関数）", () => {
  test("複数店舗の全件数・状態別件数を合計する", () => {
    const summary = summarizeDashboard([shinjuku, shibuya, ueno])
    assert.deepEqual(summary, {
      branchCount: 3, totalCount: 14, assignedCount: 2, inReviewCount: 1, approvedCount: 10, rejectedCount: 1,
      cancelledCount: 0, completionRate: 71.43,
    })
  })

  test("全体完了率は件数の加重で、店舗の完了率の単純平均ではない", () => {
    const summary = summarizeDashboard([shinjuku, shibuya])
    assert.equal(shinjuku.completionRate, 90)
    assert.equal(shibuya.completionRate, 0)
    assert.equal(summary.completionRate, 81.82)
    assert.notEqual(summary.completionRate, 45)
  })

  test("取消は分母から除く（approved / (total - cancelled)）", () => {
    const a = branchRow("1", "A", [0, 0, 1, 0, 3])
    const b = branchRow("2", "B", [1, 0, 1, 0, 1])
    // 合計: total 7, cancelled 4, approved 2 -> 2 / 3
    assert.equal(summarizeDashboard([a, b]).completionRate, 66.67)
    assert.equal(summarizeDashboard([a, b]).cancelledCount, 4)
  })

  test("分母が 0（すべて取消）のときは 0%。NaN や Infinity にならない", () => {
    const allCancelled = branchRow("1", "A", [0, 0, 0, 0, 5])
    const summary = summarizeDashboard([allCancelled])
    assert.equal(summary.completionRate, 0)
    assert.ok(Number.isFinite(summary.completionRate))
    assert.equal(weightedCompletionRate(0, 0, 0), 0)
  })

  test("店舗がない場合は件数 0・完了率 0。配列でない値は集計しない", () => {
    assert.deepEqual(summarizeDashboard([]), {
      branchCount: 0, totalCount: 0, assignedCount: 0, inReviewCount: 0, approvedCount: 0, rejectedCount: 0,
      cancelledCount: 0, completionRate: 0,
    })
    for (const invalid of [undefined, null, {}]) assert.equal(summarizeDashboard(invalid), null)
  })

  test("丸めはバックエンドの BigDecimal(scale 2, HALF_UP) と同じ", () => {
    assert.equal(weightedCompletionRate(1, 3, 0), 33.33)
    assert.equal(weightedCompletionRate(2, 3, 0), 66.67)
    assert.equal(weightedCompletionRate(1, 8, 0), 12.5)
    // 0.125 % -> 0.13 %（HALF_UP）
    assert.equal(weightedCompletionRate(1, 800, 0), 0.13)
    assert.equal(weightedCompletionRate(1, 1600, 0), 0.06)
    assert.equal(weightedCompletionRate(5, 5, 0), 100)
  })

  test("安全に表せない合計は推測せず集計しない", () => {
    const huge = { ...branchRow("1", "A", [0, 0, 0, 0, 0]), totalCount: Number.MAX_SAFE_INTEGER, approvedCount: Number.MAX_SAFE_INTEGER }
    assert.equal(summarizeDashboard([huge, huge]), null)
  })

  test("状態の割合は件数から計算し、全件数 0 でも NaN にならない", () => {
    const shares = statusShares(branchRow("1", "A", [1, 1, 2, 0, 0]))
    assert.deepEqual(shares.map(share => share.percent), [25, 25, 50, 0, 0])
    assert.deepEqual(statusShares(summarizeDashboard([])).map(share => share.percent), [0, 0, 0, 0, 0])
  })

  test("状態の色は既存の割当ステータス（StatusBadge）の対応表を使う", () => {
    assert.deepEqual(DASHBOARD_STATUS_FIELDS.map(field => DASHBOARD_FIELD_STATUS[field]),
      ["ASSIGNED", "IN_REVIEW", "APPROVED", "REJECTED", "CANCELLED"])
    assert.deepEqual(DASHBOARD_STATUS_FIELDS.map(field => statusBadgeModel("assignment", DASHBOARD_FIELD_STATUS[field]).tone),
      ["blue", "amber", "green", "red", "gray"])
  })

  test("最終取得日時はクエリの取得時刻だけから作り、値がなければ表示しない", () => {
    const at = Date.UTC(2026, 11, 21, 3, 4)
    assert.equal(formatFetchedAt(at, "ja"), new Intl.DateTimeFormat("ja-JP", { dateStyle: "medium", timeStyle: "short" }).format(at))
    assert.equal(formatFetchedAt(at, "ko"), new Intl.DateTimeFormat("ko-KR", { dateStyle: "medium", timeStyle: "short" }).format(at))
    for (const invalid of [0, undefined, null, NaN, -1, "1"]) assert.equal(formatFetchedAt(invalid, "ja"), null)
  })
})

describe("店舗カードからの遷移先", () => {
  test("店舗ごとの割当一覧・差し戻し・確認中の URL を作る", () => {
    const links = dashboardBranchLinks(branchRow("21", "新宿店", [1, 2, 3, 4, 0]), "unscoped")
    assert.deepEqual(links, {
      assignments: "/assignments?branchId=21",
      rejected: "/assignments?branchId=21&status=REJECTED",
      inReview: "/assignments?branchId=21&status=IN_REVIEW",
      reviewQueue: null,
    })
  })

  test("0 件の状態には近道を出さない", () => {
    const links = dashboardBranchLinks(branchRow("21", "新宿店", [1, 0, 3, 0, 0]), "all")
    assert.equal(links.rejected, null)
    assert.equal(links.inReview, null)
    assert.equal(links.reviewQueue, null)
    assert.equal(links.assignments, "/assignments?branchId=21")
  })

  test("店舗指定の承認待ちは HQ_ADMIN と確認できたときだけ。MEMBER・不明では店舗の権限を推測しない", () => {
    const branch = branchRow("21", "新宿店", [0, 2, 0, 0, 0])
    assert.equal(dashboardBranchLinks(branch, "all").reviewQueue, `/app/reports?${REVIEW_BRANCH_PARAM}=21`)
    for (const mode of ["unscoped", null, undefined, "HQ_ADMIN"]) {
      const links = dashboardBranchLinks(branch, mode)
      assert.equal(links.reviewQueue, null, String(mode))
      // MEMBER は確認中の割当一覧へ移動する
      assert.equal(links.inReview, "/assignments?branchId=21&status=IN_REVIEW")
    }
  })

  test("Long の店舗 ID は文字列のまま扱い、丸めない", () => {
    const big = "9007199254740993"
    assert.equal(assignmentListPath({ branchId: big }), `/assignments?branchId=${big}`)
    assert.equal(reviewQueuePath(big), `/app/reports?${REVIEW_BRANCH_PARAM}=${big}`)
    assert.throws(() => assignmentListPath({ branchId: Number.MAX_SAFE_INTEGER + 2 }))
    assert.throws(() => reviewQueuePath("0"))
    assert.throws(() => assignmentListSearch({ status: "DONE" }))
    assert.equal(assignmentListSearch({}), "")
  })
})

describe("割当一覧の URL 条件", () => {
  const parse = query => parseAssignmentListSearch(new URLSearchParams(query))

  test("店舗・状態を読み、指定がなければ従来どおり条件なし", () => {
    assert.deepEqual(parse(""), { invalid: [], filter: { branchId: "", status: "" } })
    assert.deepEqual(parse("branchId=21"), { invalid: [], filter: { branchId: "21", status: "" } })
    assert.deepEqual(parse("status=REJECTED"), { invalid: [], filter: { branchId: "", status: "REJECTED" } })
    assert.deepEqual(parse("branchId=21&status=IN_REVIEW"), { invalid: [], filter: { branchId: "21", status: "IN_REVIEW" } })
    // 関係のないパラメーターは条件にしない（tenantId を URL から読まない）
    assert.deepEqual(parse("tenantId=8&page=3"), { invalid: [], filter: { branchId: "", status: "" } })
    assert.equal(parse("branchId=9223372036854775807").filter.branchId, "9223372036854775807")
  })

  test("不正な店舗 ID・状態・重複は条件なしに広げず、不正として返す", () => {
    for (const value of ["0", "-1", "abc", "1.5", "01", " 1", "1e3", "9223372036854775808", "99999999999999999999"]) {
      assert.deepEqual(parse(`branchId=${encodeURIComponent(value)}`), { invalid: ["branchId"], filter: null }, value)
    }
    for (const value of ["DONE", "rejected", "SUBMITTED", "DRAFT", "toString"]) {
      assert.deepEqual(parse(`status=${value}`), { invalid: ["status"], filter: null }, value)
    }
    assert.deepEqual(parse("branchId=21&branchId=22"), { invalid: ["branchId"], filter: null })
    assert.deepEqual(parse("status=REJECTED&status=APPROVED"), { invalid: ["status"], filter: null })
    assert.deepEqual(parse("branchId=x&status=y"), { invalid: ["branchId", "status"], filter: null })
    // 空の値は指定なしと同じ
    assert.deepEqual(parse("branchId=&status="), { invalid: [], filter: { branchId: "", status: "" } })
  })

  test("条件の変更は 1 ページ目に戻し、もう一方の条件は保つ", () => {
    assert.deepEqual(selectTaskStatus({ branchId: "21", status: "", page: 3 }, "REJECTED"), { branchId: "21", status: "REJECTED", page: 0 })
    assert.deepEqual(selectTaskBranch({ branchId: "21", status: "REJECTED", page: 2 }, ""), { branchId: "", status: "REJECTED", page: 0 })
    const same = { branchId: "21", status: "", page: 4 }
    assert.equal(selectTaskBranch(same, "21"), same)
    assert.equal(selectTaskBranch(INITIAL_TASK_LIST, ""), INITIAL_TASK_LIST)
  })

  test("クエリのパラメーターに店舗を含め、店舗ごとにキャッシュを分ける", () => {
    assert.deepEqual(taskListParams({ branchId: "21", status: "REJECTED", page: 0 }), { page: 0, size: 20, branchId: "21", status: "REJECTED" })
    assert.deepEqual(taskListParams({ branchId: "", status: "", page: 1 }), { page: 1, size: 20 })
    const key = branchId => [...taskQueryScope(context).assignmentsKey, "list", taskListParams({ branchId, status: "", page: 0 })]
    assert.notDeepEqual(key("21"), key("22"))
    assert.notDeepEqual(key("21"), [...taskQueryScope({ userId: "3", tenantId: "8" }).assignmentsKey, "list",
      taskListParams({ branchId: "21", status: "", page: 0 })])
  })

  test("API には既存の branchId・status パラメーターだけを送り、業務一覧には branchId を送らない", async () => {
    const calls = []
    const page = { items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 }
    const api = createTaskApi({ get: async (path, options) => { calls.push([path, options.params]); return page } })
    await api.getAssignments("7", taskListParams({ branchId: "9007199254740993", status: "REJECTED", page: 0 }))
    assert.deepEqual(calls, [["/tenants/7/assignments", { page: 0, size: 20, branchId: "9007199254740993", status: "REJECTED" }]])
    await assert.rejects(api.getAssignments("7", { page: 0, size: 20, branchId: "abc" }))
    await assert.rejects(api.getAssignments("7", { page: 0, size: 20, branchId: Number.MAX_SAFE_INTEGER + 2 }))
    await assert.rejects(api.getTasks("7", { page: 0, size: 20, branchId: "21" }))
    assert.equal(calls.length, 1, "不正な店舗 ID はネットワークに送らない")
  })
})

describe("承認待ちの店舗指定（URL）", () => {
  const parse = query => parseReviewBranchParam(new URLSearchParams(query))

  test("指定なし・正しい指定・不正な指定を区別する", () => {
    assert.equal(parse(""), null)
    assert.equal(parse("assignmentId=10"), null)
    assert.deepEqual(parse(`${REVIEW_BRANCH_PARAM}=21`), { branchId: "21" })
    for (const value of ["0", "abc", "-1", "9223372036854775808"]) {
      assert.deepEqual(parse(`${REVIEW_BRANCH_PARAM}=${value}`), { branchId: null }, value)
    }
    assert.deepEqual(parse(`${REVIEW_BRANCH_PARAM}=21&${REVIEW_BRANCH_PARAM}=22`), { branchId: null })
  })

  test("報告画面は assignmentId の既存の処理を保ち、店舗指定は承認待ち一覧だけに渡す", () => {
    const page = read("pages/ReportPage.jsx")
    assert.match(page, /parseAssignmentParam\(params\.get\("assignmentId"\)\)/)
    assert.match(page, /const reviewRequest = parseReviewBranchParam\(params\)/)
    assert.match(page, /key=\{JSON\.stringify\(\[scope\.userId, scope\.tenantId, reviewKey\]\)\}/)
    assert.match(page, /reviewRequest=\{reviewRequest\}/)
    assert.doesNotMatch(page, /params\.get\("tenantId"\)|params\.get\("branchId"\)/)
  })
})

for (const language of ["ja", "ko"]) {
  const ja = language === "ja"
  const dashboard = ja ? jaDashboard.dashboard : koDashboard.dashboard

  describe(`${language} ダッシュボードの表示`, () => {
    const page = (seed, outlet = context) => render(h(DashboardPage), { path: "/dashboard", seed, outlet })
    const seedDashboard = (client, branches = [shinjuku, shibuya], ctx = context) =>
      client.setQueryData(dashboardKey(ctx), { branches })

    test("HQ_ADMIN: 加重の全体完了率・合計・店舗カード・承認待ちの近道を表示する", async () => {
      await i18n.changeLanguage(language)
      const html = page(client => {
        seedDashboard(client)
        seedRole(client, "HQ_ADMIN")
      })
      assert.ok(html.includes(dashboard.summary.title))
      assert.ok(html.includes(dashboard.summary.scopeHq.replace("{{branches}}", "2")))
      assert.ok(html.includes(ja ? "81.82%" : "81.82%"))
      assert.ok(!html.includes("45.00%"), "店舗の完了率の単純平均は表示しない")
      assert.ok(html.includes("新宿店") && html.includes("渋谷店"))
      assert.ok(html.includes('href="/assignments?branchId=21"'))
      assert.ok(html.includes('href="/assignments?branchId=21&amp;status=REJECTED"'))
      assert.ok(html.includes('href="/assignments?branchId=22&amp;status=IN_REVIEW"'))
      assert.ok(html.includes(`href="/app/reports?${REVIEW_BRANCH_PARAM}=22"`))
      // 0 件の状態の近道は出さない
      assert.ok(!html.includes('href="/assignments?branchId=22&amp;status=REJECTED"'))
      assert.ok(!html.includes(`href="/app/reports?${REVIEW_BRANCH_PARAM}=21"`))
      assert.ok(html.includes(dashboard.actions.viewRejected.replace("{{n}}", "1")))
      assert.ok(html.includes(dashboard.actions.viewInReview.replace("{{n}}", "1")))
      assert.ok(html.includes(dashboard.branchList.reviewQueueNote))
      // 進捗バーは数値を支援技術に伝える
      assert.ok(html.includes('role="progressbar"'))
      assert.ok(html.includes('aria-valuenow="81.82"'))
      assert.ok(html.includes('aria-valuenow="90"'))
      // 状態は色だけでなく文言と件数で示す
      for (const field of DASHBOARD_STATUS_FIELDS) assert.ok(html.includes(dashboard.status[field]), field)
      // API にない期限超過件数は表示しない
      assert.ok(!html.includes(ja ? "期限超過" : "기한 초과"))
    })

    test("MEMBER: 閲覧範囲の集計と明示し、店舗指定の承認待ちは出さず確認中の割当一覧へ案内する", async () => {
      await i18n.changeLanguage(language)
      const html = page(client => {
        seedDashboard(client)
        seedRole(client, "MEMBER")
      })
      assert.ok(html.includes(dashboard.summary.scopeMember.replace("{{branches}}", "2")))
      assert.ok(!html.includes(dashboard.summary.scopeHq.replace("{{branches}}", "2")))
      assert.ok(!html.includes(`/app/reports?${REVIEW_BRANCH_PARAM}`))
      assert.ok(!html.includes(dashboard.branchList.reviewQueueNote))
      assert.ok(html.includes('href="/assignments?branchId=22&amp;status=IN_REVIEW"'))
    })

    test("役割の取得前・失敗では HQ_ADMIN 用の近道を出さない", async () => {
      await i18n.changeLanguage(language)
      const pending = page(client => seedDashboard(client))
      const failed = page(client => {
        seedDashboard(client)
        seedError(client, myTenantsKey("3"), 500)
      })
      // 別の会社で HQ_ADMIN でも、現在の会社の役割にはならない
      const otherTenant = page(client => {
        seedDashboard(client)
        seedRole(client, "HQ_ADMIN", { tenantId: "8" })
      })
      for (const html of [pending, failed, otherTenant]) {
        assert.ok(!html.includes(`/app/reports?${REVIEW_BRANCH_PARAM}`))
        assert.ok(html.includes("新宿店"))
      }
      assert.ok(pending.includes(dashboard.summary.scopeUnknown.replace("{{branches}}", "2")))
    })

    test("最終取得日時を表示し、更新ボタンを出す", async () => {
      await i18n.changeLanguage(language)
      const html = page(client => seedDashboard(client))
      assert.ok(html.includes(dashboard.fetchedAt.split("{{time}}")[0]))
      assert.ok(html.includes(dashboard.actions.refresh))
    })

    test("最初の読み込み中は数値を出さずに読み込み表示だけにする", async () => {
      await i18n.changeLanguage(language)
      const html = page(() => {})
      assert.ok(html.includes(dashboard.loading))
      assert.ok(!html.includes(dashboard.summary.title))
      assert.ok(!html.includes(dashboard.fetchedAt.split("{{time}}")[0]))
    })

    test("業務がない（店舗が返らない）ときは空の案内で、集計は出さない", async () => {
      await i18n.changeLanguage(language)
      const html = page(client => seedDashboard(client, []))
      assert.ok(html.includes(dashboard.empty.title))
      assert.ok(!html.includes(dashboard.summary.title))
      assert.ok(!html.includes('role="alert"'))
    })

    test("一般的な取得失敗はエラー表示で、空の案内や数値と区別する", async () => {
      await i18n.changeLanguage(language)
      const html = page(client => seedError(client, dashboardKey(context), 500))
      assert.ok(html.includes('role="alert"'))
      assert.ok(!html.includes(dashboard.empty.title))
      assert.ok(!html.includes(dashboard.summary.title))
    })

    for (const status of [401, 403]) {
      test(`${status} の後は以前の数値・近道を表示せず、会社の選び直しを案内する`, async () => {
        await i18n.changeLanguage(language)
        const html = page(client => {
          seedError(client, dashboardKey(context), status)
          seedRole(client, "HQ_ADMIN")
        })
        assert.ok(html.includes(dashboard.access.revokedTitle))
        assert.ok(!html.includes("新宿店"))
        assert.ok(!html.includes("/assignments?branchId"))
        assert.ok(!html.includes(dashboard.summary.title))
      })
    }

    test("会社 A から B に切り替えると、A の集計・店舗カード・店舗名を表示しない", async () => {
      await i18n.changeLanguage(language)
      const companyB = { userId: "3", tenantId: "8" }
      const html = page(client => {
        seedDashboard(client, [shinjuku, shibuya], context)
        seedRole(client, "HQ_ADMIN")
      }, companyB)
      assert.ok(!html.includes("新宿店") && !html.includes("渋谷店"))
      assert.ok(!html.includes(dashboard.summary.title))
      assert.ok(!html.includes("/assignments?branchId=21"))
      assert.ok(html.includes(dashboard.loading), "B のデータが確認できるまでは数値を出さない")
      const bOnly = page(client => {
        seedDashboard(client, [shinjuku, shibuya], context)
        seedDashboard(client, [ueno], companyB)
      }, companyB)
      assert.ok(bOnly.includes("上野店"))
      assert.ok(!bOnly.includes("新宿店"))
    })

    test("別のアカウントに切り替えると、前の利用者の店舗データと承認待ちの近道を表示しない", async () => {
      await i18n.changeLanguage(language)
      const member = { userId: "4", tenantId: "7" }
      const html = page(client => {
        seedDashboard(client, [shinjuku, shibuya], context)
        seedRole(client, "HQ_ADMIN", { userId: "3" })
        seedRole(client, "MEMBER", { userId: "4" })
        seedDashboard(client, [shibuya], member)
      }, member)
      assert.ok(!html.includes("新宿店"))
      assert.ok(!html.includes(`/app/reports?${REVIEW_BRANCH_PARAM}`))
      assert.ok(html.includes(dashboard.summary.scopeMember.replace("{{branches}}", "1")))
    })

    test("会社が選択されていない（不正な文脈）ときは API を使わず案内する", async () => {
      await i18n.changeLanguage(language)
      const html = page(client => seedDashboard(client), { userId: "3", tenantId: "x" })
      assert.ok(html.includes(dashboard.noTenant.title))
      assert.ok(html.includes('href="/tenants/select"'))
      assert.ok(!html.includes("新宿店"))
    })

    test("店舗名・長い名前は原文のまま表示する", async () => {
      await i18n.changeLanguage(language)
      const longName = "とても長い店舗名".repeat(12)
      const html = page(client => seedDashboard(client, [branchRow("21", longName, [1, 0, 0, 0, 0])]))
      assert.ok(html.includes(longName))
      assert.ok(html.includes("wrap-anywhere"))
    })
  })

  describe(`${language} 割当一覧の店舗・状態の絞り込み`, () => {
    const listKey = (filter, ctx = context) =>
      [...taskQueryScope(ctx).assignmentsKey, "list", taskListParams({ page: 0, ...filter })]
    const pageData = items => ({ items, page: 0, size: 20, totalElements: items.length, totalPages: items.length ? 1 : 0 })
    const item = (id, status, branchId = "21") =>
      ({ id, taskId: "90", branchId, title: `業務 ${id}`, dueAt: "2026-12-24T10:00:00", status, overdue: false })
    const list = (path, seed, outlet) => render(h(AssignmentListPage), { path, seed, outlet })
    const common = ja ? jaCommon : koCommon

    test("URL の店舗・状態で絞り込み、店舗名と状態を表示する", async () => {
      await i18n.changeLanguage(language)
      const html = list("/assignments?branchId=21&status=REJECTED", client => {
        client.setQueryData(listKey({ branchId: "21", status: "REJECTED" }), pageData([item("5", "REJECTED")]))
        client.setQueryData(branchKey(context), [{ id: "21", name: "新宿店", address: null, status: "ACTIVE" }])
      })
      assert.ok(html.includes(common.task.assignment.branchFilter.replace("{{branch}}", "新宿店")))
      assert.ok(html.includes(common.task.assignment.clearBranchFilter))
      assert.ok(html.includes(common.task.assignment.clearFilter))
      assert.ok(html.includes(`value="REJECTED" selected="">`))
      assert.ok(html.includes(common.task.assignment.filteredBy.replace("{{status}}", ja ? "差し戻し" : "반려")))
      assert.ok(html.includes('href="/assignments/5"'))
    })

    test("店舗名がない店舗（別会社の ID など）は ID 表示にし、他の会社の名前を使わない", async () => {
      await i18n.changeLanguage(language)
      const companyB = { userId: "3", tenantId: "8" }
      const html = list("/assignments?branchId=21", client => {
        client.setQueryData(branchKey(context), [{ id: "21", name: "新宿店", address: null, status: "ACTIVE" }])
        client.setQueryData(listKey({ branchId: "21" }, companyB), pageData([]))
      }, companyB)
      assert.ok(!html.includes("新宿店"))
      assert.ok(html.includes(common.task.assignment.branchFallback.replace("{{id}}", "21")))
      assert.ok(html.includes(common.task.assignment.emptyFiltered))
    })

    test("会社 A の一覧キャッシュは会社 B の同じ条件では表示しない", async () => {
      await i18n.changeLanguage(language)
      const companyB = { userId: "3", tenantId: "8" }
      const html = list("/assignments?branchId=21", client => {
        client.setQueryData(listKey({ branchId: "21" }), pageData([item("5", "ASSIGNED")]))
      }, companyB)
      assert.ok(!html.includes('href="/assignments/5"'))
    })

    for (const query of ["branchId=abc", "branchId=0", "status=DONE", "branchId=21&branchId=22", "status=REJECTED&status=APPROVED"]) {
      test(`不正な URL 条件（${query}）は全件に広げず、説明と解除を表示する`, async () => {
        await i18n.changeLanguage(language)
        const html = list(`/assignments?${query}`, client => {
          // 条件なしの一覧がキャッシュにあっても表示しない
          client.setQueryData(listKey({}), pageData([item("5", "ASSIGNED")]))
        })
        assert.ok(html.includes('role="alert"'))
        assert.ok(html.includes(common.task.assignment.invalidFilterTitle))
        assert.ok(html.includes(common.task.assignment.showAll))
        assert.ok(!html.includes('href="/assignments/5"'))
        assert.ok(!html.includes(common.task.assignment.clearBranchFilter))
      })
    }

    test("URL の条件がなければ従来どおり全件の一覧を表示する", async () => {
      await i18n.changeLanguage(language)
      const html = list("/assignments", client => client.setQueryData(listKey({}), pageData([item("5", "ASSIGNED")])))
      assert.ok(html.includes('href="/assignments/5"'))
      assert.ok(!html.includes(common.task.assignment.clearFilter))
      assert.ok(!html.includes(common.task.assignment.invalidFilterTitle))
    })
  })

  describe(`${language} 承認待ちの店舗指定`, () => {
    const branch = (id, name) => ({ id, name, address: null, status: "ACTIVE" })
    const reportScope = reportQueryScope(context)
    const queue = (reviewRequest, seed, outlet = context) =>
      render(h(ReportReviewQueue, { scope: reportQueryScope(outlet), context: outlet, reviewRequest }), { seed, outlet })
    const common = ja ? jaCommon : koCommon

    test("HQ_ADMIN で現在の会社の有効な店舗なら、その店舗を選んだ状態で承認待ちを表示する", async () => {
      await i18n.changeLanguage(language)
      const html = queue({ branchId: "22" }, client => {
        seedRole(client, "HQ_ADMIN")
        client.setQueryData(branchKey(context), [branch("21", "新宿店"), branch("22", "渋谷店")])
        client.setQueryData(reportScope.queueKey("22", 0), { items: [], page: 0, size: 10, totalElements: 0, totalPages: 0 })
      })
      assert.ok(html.includes('<option value="22" selected="">渋谷店</option>'))
      assert.ok(html.includes(common.reports.showingBranch))
      assert.match(html, /<strong[^>]*>渋谷店<\/strong>/)
      assert.ok(!html.includes(common.reports.requestedBranchUnavailable))
    })

    test("MEMBER には店舗ごとの権限を推測せず、指定を使わないことを案内する（全店舗に広げて自動検索しない）", async () => {
      await i18n.changeLanguage(language)
      const html = queue({ branchId: "21" }, client => {
        seedRole(client, "MEMBER")
        client.setQueryData(branchKey(context), [branch("21", "新宿店")])
      })
      assert.ok(html.includes(common.reports.requestedBranchUnavailable))
      assert.ok(!html.includes("新宿店"))
      assert.ok(!html.includes(common.reports.showingBranch), "自動で検索しない")
    })

    test("HQ_ADMIN でも一覧にない店舗・不正な指定・店舗一覧の失敗では検索しない", async () => {
      await i18n.changeLanguage(language)
      const missing = queue({ branchId: "99" }, client => {
        seedRole(client, "HQ_ADMIN")
        client.setQueryData(branchKey(context), [branch("21", "新宿店")])
      })
      const invalid = queue({ branchId: null }, client => {
        seedRole(client, "HQ_ADMIN")
        client.setQueryData(branchKey(context), [branch("21", "新宿店"), branch("22", "渋谷店")])
      })
      const failed = queue({ branchId: "21" }, client => {
        seedRole(client, "HQ_ADMIN")
        seedError(client, branchKey(context), 500)
      })
      for (const html of [missing, invalid, failed]) {
        assert.ok(html.includes(common.reports.requestedBranchUnavailable))
        assert.ok(!html.includes(common.reports.showingBranch))
      }
    })

    test("役割の確認中は確認中と表示し、まだ検索しない", async () => {
      await i18n.changeLanguage(language)
      const html = queue({ branchId: "21" }, () => {})
      assert.ok(html.includes(common.reports.requestedBranchChecking))
      assert.ok(!html.includes(common.reports.requestedBranchUnavailable))
      assert.ok(!html.includes(common.reports.showingBranch))
    })

    test("会社を切り替えた後は前の会社の店舗一覧で指定を確認しない", async () => {
      await i18n.changeLanguage(language)
      const companyB = { userId: "3", tenantId: "8" }
      const html = queue({ branchId: "21" }, client => {
        seedRole(client, "HQ_ADMIN", { tenantId: "8" })
        client.setQueryData(branchKey(context), [branch("21", "新宿店")])
      }, companyB)
      assert.ok(!html.includes("新宿店"))
      assert.ok(!html.includes(common.reports.showingBranch))
    })

    test("指定がない場合は従来どおり（案内なし・自動検索なし）", async () => {
      await i18n.changeLanguage(language)
      const html = queue(null, client => {
        seedRole(client, "HQ_ADMIN")
        client.setQueryData(branchKey(context), [branch("21", "新宿店"), branch("22", "渋谷店")])
      })
      assert.ok(!html.includes(common.reports.requestedBranchUnavailable))
      assert.ok(!html.includes(common.reports.requestedBranchChecking))
      assert.ok(!html.includes(common.reports.showingBranch))
    })

    test("報告画面: assignmentId の画面と承認待ちの店舗指定が同時にあっても既存の報告表示を保つ", async () => {
      await i18n.changeLanguage(language)
      const html = render(h(ReportPage), { path: `/app/reports?${REVIEW_BRANCH_PARAM}=21`, routePath: "/app/reports" })
      assert.ok(html.includes(common.reports.reviewQueue))
      assert.ok(html.includes(common.reports.requestedBranchChecking))
    })
  })
}

describe("翻訳と境界", () => {
  const flat = (object, prefix = "") => Object.entries(object).flatMap(([key, value]) =>
    value && typeof value === "object" ? flat(value, `${prefix}${key}.`) : [`${prefix}${key}`])
  const variables = text => [...String(text).matchAll(/\{\{(\w+)\}\}/g)].map(match => match[1]).sort()
  const lookup = (locale, key) => key.split(".").reduce((value, part) => value?.[part], locale)

  test("ダッシュボードの日韓の訳は同じキー・同じ変数を持つ", () => {
    assert.deepEqual(flat(jaDashboard).sort(), flat(koDashboard).sort())
    for (const key of flat(jaDashboard)) {
      assert.deepEqual(variables(lookup(jaDashboard, key)), variables(lookup(koDashboard, key)), key)
    }
  })

  test("追加した割当一覧・承認待ちの訳は両言語にあり、変数が一致する", () => {
    const keys = ["task.assignment.branchFilter", "task.assignment.clearBranchFilter", "task.assignment.invalidFilterTitle",
      "task.assignment.invalidFilterDescription", "task.assignment.showAll", "reports.requestedBranchUnavailable",
      "reports.requestedBranchChecking"]
    for (const key of keys) {
      const jaText = lookup(jaCommon, key)
      const koText = lookup(koCommon, key)
      assert.ok(String(jaText ?? "").trim() && String(koText ?? "").trim(), key)
      assert.deepEqual(variables(jaText), variables(koText), key)
    }
    // 使用中のキーがすべて登録されている
    const sources = [read("features/task/pages/AssignmentListPage.jsx"), read("features/reports/components/ReportReviewQueue.jsx")]
    for (const text of sources) {
      for (const match of text.matchAll(/["'`]((?:task|reports)\.[A-Za-z0-9_.]+)["'`]/g)) {
        assert.ok(lookup(jaCommon, match[1]) !== undefined && lookup(koCommon, match[1]) !== undefined, match[1])
      }
    }
  })

  test("日本語のダッシュボードは既存の用語（店舗）に合わせる", () => {
    assert.doesNotMatch(JSON.stringify(jaDashboard), /支店/)
  })

  test("割当一覧の URL 条件は店舗・状態だけを読み、会社を URL から決めない", () => {
    const hook = read("features/task/hooks/useAssignmentListState.js")
    assert.match(hook, /parseAssignmentListSearch\(searchParams\)/)
    assert.doesNotMatch(hook, /tenantId|setTenantId|\/tenants\/me|localStorage|sessionStorage/)
    const page = read("features/task/pages/AssignmentListPage.jsx")
    assert.match(page, /useAssignmentListState\(\)/)
    // 不正な条件ではリクエストしない
    assert.match(page, /useAssignments\(invalidFilter \? null : context, taskListParams\(list\)\)/)
  })

  test("ダッシュボードは保護された API・既存の役割クエリだけを使い、JWT やメンバーシップで権限を探らない", () => {
    const sources = ["pages/DashboardPage.jsx", "components/DashboardProgress.jsx", "lib/dashboardLinks.js", "lib/dashboardSummary.js"]
      .map(name => read(`features/dashboard/${name}`)).join("\n")
    assert.doesNotMatch(sources, /jwt|atob|accessToken|memberships|localStorage|sessionStorage|from "axios"/i)
    assert.doesNotMatch(sources, /refetchInterval/, "自動ポーリングはしない")
    const page = read("features/dashboard/pages/DashboardPage.jsx")
    assert.match(page, /useQuery\(myTenantsQueryOptions\(protectedApi, context\?\.userId\)\)/)
    assert.match(page, /if \(!denied && isDashboardAccessRevoked\(query\.error\)\) setDenied\(true\)/)
    assert.match(page, /if \(denied\) discardCache\(\)/)
    // 取得中は更新ボタンを無効にして二重の要求を防ぐ
    assert.match(page, /disabled=\{refreshing\}/)
    assert.match(page, /query\.refetch\(\{ cancelRefetch: false \}\)/)
  })

  test("ダッシュボードの API 呼び出しは変えていない（GET /tenants/{id}/dashboard だけ）", async () => {
    const calls = []
    const api = createDashboardApi({ get: async (path, options) => { calls.push([path, options]); return { branches: [] } } })
    await api.getDashboard("7")
    assert.deepEqual(calls.map(([path, options]) => [path, Object.keys(options)]), [["/tenants/7/dashboard", ["signal"]]])
  })
})
