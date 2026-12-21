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
import { formatDateTime } from "../src/lib/formatDateTime.js"
import {
  assignmentDeadline, DUE_SOON_HOURS, latestReportId, reviewableBranchMode, sortAssignmentsForPage, statusBadgeModel,
} from "../src/lib/workStatus.js"
import { taskQueryScope } from "../src/features/task/lib/taskQueryScope.js"
import { INITIAL_TASK_LIST, taskListParams } from "../src/features/task/lib/taskListState.js"
import { ASSIGNMENT_STATUSES, TASK_STATUSES } from "../src/features/task/lib/taskApiContract.js"
import { reportQueryScope } from "../src/features/reports/lib/reportQueryScope.js"
import { activeBranchOptions } from "../src/features/organization/api/organizationQueries.js"
import { myTenantsQueryOptions } from "../src/features/organization/api/myTenantsQuery.js"

globalThis.document = { documentElement: {} }
Object.defineProperty(globalThis, "localStorage", {
  configurable: true,
  value: { getItem: () => null, setItem: () => {} },
})
onlineManager.setOnline(false)
const { default: i18n, i18nReady } = await import("../src/i18n/index.js")
await i18nReady

// i18nWorkScreens.test.js と同じ方法で JSX を Node のサーバーレンダラー向けに変換する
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
const [{ StatusBadge, DeadlineBadge }, { default: AssignmentListPage }, { default: AssignmentDetailPage },
  { default: ReportReviewQueue }, { default: ReportHistory }] = await Promise.all([
  import("../src/components/common/StatusBadge.jsx"),
  import("../src/features/task/pages/AssignmentListPage.jsx"),
  import("../src/features/task/pages/AssignmentDetailPage.jsx"),
  import("../src/features/reports/components/ReportReviewQueue.jsx"),
  import("../src/features/reports/components/ReportHistory.jsx"),
])
hooks.deregister()

const read = path => readFileSync(new URL(`../src/${path}`, import.meta.url), "utf8")
const context = { userId: "3", tenantId: "7" }
const taskScope = taskQueryScope(context)
const reportScope = reportQueryScope(context)
const branchKey = context => activeBranchOptions(null, context).queryKey
const myTenantsKey = myTenantsQueryOptions(null, context.userId).queryKey
const HOUR = 60 * 60 * 1000

// API の LocalDateTime（オフセットなし）を基準時刻からの相対時間で作る
function localDateTime(ms) {
  const d = new Date(ms)
  const pad = value => String(value).padStart(2, "0")
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}:00`
}

function row(id, status, overdue, dueAt = "2026-12-24T10:00:00") {
  return { id, taskId: "90", branchId: "21", title: `業務 ${id}`, dueAt, status, overdue }
}

function render(element, { path = "/", routePath = path.split("?")[0], seed = () => {}, outlet = context } = {}) {
  // 失敗済みのクエリをマウント時に取り直さず、そのまま表示させる（seedError 用）
  const client = new QueryClient({ defaultOptions: { queries: { retryOnMount: false } } })
  seed(client)
  const routes = h(Routes, null, h(Route, { element: h(Outlet, { context: outlet }) }, h(Route, { path: routePath, element })))
  return renderToStaticMarkup(h(I18nextProvider, { i18n },
    h(QueryClientProvider, { client }, h(MemoryRouter, { initialEntries: [path] }, routes))))
}

// サーバーで失敗した状態のクエリを用意する（オフラインのため再取得は走らない）
function seedError(client, queryKey, status) {
  const query = client.getQueryCache().build(client, { queryKey })
  query.setState({ status: "error", error: Object.assign(new Error("failed"), { status }), fetchStatus: "idle" })
}

describe("ステータスバッジの表示モデル", () => {
  test("割当の 5 状態はそれぞれ別の色と既存の文言キーを使う", () => {
    const tones = ASSIGNMENT_STATUSES.map(status => statusBadgeModel("assignment", status))
    assert.deepEqual(tones.map(model => model.tone), ["blue", "amber", "green", "red", "gray"])
    assert.deepEqual(tones.map(model => model.labelKey), ASSIGNMENT_STATUSES.map(s => `reportFlow.assignmentStatus.${s}`))
  })

  test("業務・報告の状態は各ドメインのキーを使い、別ドメインの状態は不明として扱う", () => {
    assert.deepEqual(TASK_STATUSES.map(s => statusBadgeModel("task", s).labelKey), TASK_STATUSES.map(s => `task.status.${s}`))
    assert.equal(statusBadgeModel("report", "SUBMITTED").labelKey, "reports.SUBMITTED")
    assert.equal(statusBadgeModel("report", "SUBMITTED").tone, "amber")
    for (const [domain, status] of [["report", "ASSIGNED"], ["report", "CANCELLED"], ["task", "APPROVED"],
      ["assignment", "SUBMITTED"], ["assignment", "FUTURE"], ["assignment", null], ["assignment", "toString"], ["other", "APPROVED"]]) {
      assert.deepEqual(statusBadgeModel(domain, status), { known: false, tone: "neutral", labelKey: "common.unknownStatus" },
        `${domain}:${status}`)
    }
  })

  for (const [language, labels] of [
    ["ja", ["割当済み", "確認中", "承認済み", "差し戻し", "取消済み", "不明なステータス", "期限超過", "期限間近"]],
    ["ko", ["할당됨", "검토 중", "승인 완료", "반려", "취소됨", "알 수 없는 상태", "기한 초과", "마감 임박"]],
  ]) {
    test(`${language} のバッジは文言で状態を示し、言語に合わせて切り替わる`, async () => {
      await i18n.changeLanguage(language)
      const html = render(h("div", null,
        ...ASSIGNMENT_STATUSES.map(status => h(StatusBadge, { key: status, domain: "assignment", status })),
        h(StatusBadge, { domain: "assignment", status: "FUTURE_STATUS" }),
        h(DeadlineBadge, { state: "overdue" }), h(DeadlineBadge, { state: "dueSoon" }), h(DeadlineBadge, { state: null })))
      for (const label of labels) assert.ok(html.includes(`${label}</span>`), label)
      assert.doesNotMatch(html, /FUTURE_STATUS|reportFlow\.|common\./)
      assert.equal(html.match(/data-deadline=/g).length, 2)
    })
  }
})

describe("期限超過・期限間近", () => {
  const now = Date.UTC(2026, 11, 21, 3, 0)

  test("期限超過はサーバーの overdue だけで判定し、承認済み・取消済みには出さない", () => {
    for (const status of ["ASSIGNED", "IN_REVIEW", "REJECTED"]) assert.equal(assignmentDeadline(row("1", status, true), now), "overdue")
    for (const status of ["APPROVED", "CANCELLED", "FUTURE", undefined]) assert.equal(assignmentDeadline(row("1", status, true), now), null)
    // 期限を過ぎていても overdue が false なら推測で期限超過にしない
    assert.equal(assignmentDeadline(row("1", "ASSIGNED", false, localDateTime(now - HOUR)), now), null)
  })

  test(`期限間近は未完了で ${DUE_SOON_HOURS} 時間以内のときだけ`, () => {
    assert.equal(assignmentDeadline(row("1", "ASSIGNED", false, localDateTime(now + 2 * HOUR)), now), "dueSoon")
    assert.equal(assignmentDeadline(row("1", "REJECTED", false, localDateTime(now + 24 * HOUR)), now), "dueSoon")
    assert.equal(assignmentDeadline(row("1", "ASSIGNED", false, localDateTime(now + 25 * HOUR)), now), null)
    assert.equal(assignmentDeadline(row("1", "APPROVED", false, localDateTime(now + 2 * HOUR)), now), null)
    assert.equal(assignmentDeadline(row("1", "CANCELLED", false, localDateTime(now + 2 * HOUR)), now), null)
    for (const dueAt of [null, "", "invalid"]) assert.equal(assignmentDeadline(row("1", "ASSIGNED", false, dueAt), now), null)
    assert.equal(assignmentDeadline(null, now), null)
  })
})

describe("割当一覧のページ内の並び順", () => {
  test("期限超過の未完了 → 差し戻し → 割当済み → 確認中 → 承認済み → 取消済みの順で、同じグループはサーバー順を保つ", () => {
    const items = [
      row("1", "APPROVED", false), row("2", "CANCELLED", false), row("3", "IN_REVIEW", false),
      row("4", "ASSIGNED", false), row("5", "REJECTED", false), row("6", "ASSIGNED", true),
      row("7", "ASSIGNED", false), row("8", "FUTURE", false), row("9", "IN_REVIEW", true),
    ]
    const before = items.map(item => item.id)
    assert.deepEqual(sortAssignmentsForPage(items).map(item => item.id), ["6", "9", "5", "4", "7", "3", "1", "2", "8"])
    assert.deepEqual(items.map(item => item.id), before, "入力の配列は変更しない")
    for (const invalid of [undefined, null, {}]) assert.deepEqual(sortAssignmentsForPage(invalid), [])
  })
})

describe("最新の報告の識別", () => {
  test("1 ページ目の最大 revision だけを最新とし、2 ページ目以降には最新を付けない", () => {
    const items = [{ id: "33", revisionNo: 3 }, { id: "32", revisionNo: 2 }, { id: "31", revisionNo: 1 }]
    assert.equal(latestReportId(0, items), "33")
    assert.equal(latestReportId(0, [...items].reverse()), "33")
    assert.equal(latestReportId(1, items), null)
    assert.equal(latestReportId(0, []), null)
    assert.equal(latestReportId(0, undefined), null)
  })
})

const listItems = [
  row("1", "APPROVED", false), row("2", "ASSIGNED", false), row("3", "REJECTED", true), row("4", "CANCELLED", false),
]

function seedList(client, { items = listItems, status = "", totalElements = items.length, branches } = {}) {
  client.setQueryData([...taskScope.assignmentsKey, "list", taskListParams({ ...INITIAL_TASK_LIST, status })], {
    items, page: 0, size: 20, totalElements, totalPages: totalElements ? 1 : 0,
  })
  if (branches) client.setQueryData(branchKey(context), branches)
}

for (const language of ["ja", "ko"]) {
  const ja = language === "ja"

  describe(`${language} 割当業務一覧`, () => {
    test("未完了を先に表示し、件数・店舗名・バッジを表示する。承認・取消には期限超過を出さない", async () => {
      await i18n.changeLanguage(language)
      const html = render(h(AssignmentListPage), {
        path: "/assignments",
        seed: client => seedList(client, {
          items: [...listItems, row("5", "APPROVED", true), row("6", "CANCELLED", true)], totalElements: 6,
          branches: [{ id: "21", name: "新宿店", address: null, status: "ACTIVE" }],
        }),
      })
      const order = [...html.matchAll(/<h2[^>]*><a[^>]*href="\/assignments\/(\d+)"/g)].map(match => match[1])
      assert.deepEqual(order, ["3", "2", "1", "5", "4", "6"])
      assert.ok(html.includes(ja ? "全6件" : "전체 6건"))
      assert.ok(html.includes("新宿店"))
      assert.ok(!html.includes(ja ? "店舗ID 21" : "지점 ID 21"))
      assert.equal(html.match(/data-deadline="overdue"/g).length, 1, "期限超過は未完了の差し戻しだけ")
      assert.ok(html.includes(ja ? "表示中のページ内では" : "현재 페이지 안에서는"), "並び替えの範囲を明示する")
      assert.ok(html.includes(formatDateTime(listItems[0].dueAt, language)))
      assert.doesNotMatch(html, />(?:ASSIGNED|REJECTED|APPROVED|CANCELLED|IN_REVIEW)</)
    })

    test("店舗名を取得できない場合は店舗 ID の表示に戻す", async () => {
      await i18n.changeLanguage(language)
      const html = render(h(AssignmentListPage), { path: "/assignments", seed: client => seedList(client) })
      assert.ok(html.includes(ja ? "店舗ID 21" : "지점 ID 21"))
    })

    test("結果がないときは空の案内、取得に失敗したときはエラーを表示し、空とは区別する", async () => {
      await i18n.changeLanguage(language)
      const empty = render(h(AssignmentListPage), { path: "/assignments", seed: client => seedList(client, { items: [] }) })
      assert.ok(empty.includes(ja ? "割当業務がありません。" : "할당된 업무가 없습니다."))
      assert.ok(empty.includes(ja ? "全0件" : "전체 0건"))
      const failed = render(h(AssignmentListPage), {
        path: "/assignments",
        seed: client => seedError(client, [...taskScope.assignmentsKey, "list", taskListParams(INITIAL_TASK_LIST)], 500),
      })
      assert.ok(failed.includes('role="alert"'))
      assert.ok(!failed.includes(ja ? "割当業務がありません。" : "할당된 업무가 없습니다."))
    })
  })

  describe(`${language} 割当業務詳細`, () => {
    const detail = {
      id: "10", taskId: "90", version: 4, taskVersion: 1, branchId: "21", title: "原文 제목",
      content: "1行目\n2行目", dueAt: "2026-12-24T10:08:00", status: "APPROVED", overdue: false, canSubmit: false,
      assigneeMembershipId: null,
    }
    const history = {
      items: [
        { id: "32", assignmentId: "10", revisionNo: 2, status: "APPROVED", submittedAt: "2026-12-21T05:23:00Z" },
        { id: "31", assignmentId: "10", revisionNo: 1, status: "REJECTED", submittedAt: "2026-12-21T05:15:00Z" },
      ],
      page: 0, size: 10, totalElements: 2, totalPages: 1,
    }
    const latest = {
      ...history.items[0], memo: "報告 원문", rejectionReason: null, reviewedAt: "2026-12-21T06:00:00Z", attachments: [],
    }

    function seedDetail(client, assignment = detail) {
      client.setQueryData([...taskScope.assignmentsKey, "detail", assignment.id], assignment)
      client.setQueryData(branchKey(context), [{ id: "21", name: "新宿店", address: null, status: "ACTIVE" }])
    }

    test("状態・店舗名・業務内容・最新の報告・報告履歴を 1 画面で確認できる", async () => {
      await i18n.changeLanguage(language)
      const html = render(h(AssignmentDetailPage), {
        path: "/assignments/10", routePath: "/assignments/:assignmentId",
        seed: client => {
          seedDetail(client)
          client.setQueryData(reportScope.historyKey("10", 0), history)
          client.setQueryData(reportScope.detailKey("32"), latest)
        },
      })
      assert.ok(html.includes("新宿店"))
      assert.ok(html.includes("1行目\n2行目"), "業務内容の改行を保つ")
      assert.ok(html.includes(ja ? "閲覧可能な最新の報告" : "열람 가능한 최신 보고"))
      assert.ok(html.includes("報告 원문"))
      assert.ok(html.includes(formatDateTime(latest.reviewedAt, language)))
      assert.ok(html.includes(ja ? "報告履歴" : "보고 이력"))
      // 履歴では最新（第2版）にだけ「最新」を付け、過去の差し戻し（第1版）も残す
      assert.equal(html.match(new RegExp(`>${ja ? "閲覧可能な最新" : "열람 가능한 최신"}</span>`, "g")).length, 1)
      assert.ok(html.includes(ja ? "第1版" : "1차 보고"))
      assert.ok(html.includes(ja ? "差し戻し" : "반려"))
      // 承認済みは提出・担当変更を出さない（既存の判定のまま）
      assert.ok(!html.includes(ja ? "担当者を変更" : "담당자 변경"))
      assert.ok(!html.includes(ja ? "報告の提出" : "보고 제출"))
    })

    test("差し戻しの最新報告では理由と再提出の導線を表示する", async () => {
      await i18n.changeLanguage(language)
      const rejected = { ...detail, status: "REJECTED", canSubmit: true, overdue: true }
      const html = render(h(AssignmentDetailPage), {
        path: "/assignments/10", routePath: "/assignments/:assignmentId",
        seed: client => {
          seedDetail(client, rejected)
          client.setQueryData(reportScope.historyKey("10", 0), { ...history, items: [history.items[1]], totalElements: 1 })
          client.setQueryData(reportScope.detailKey("31"), {
            ...history.items[1], memo: "初回", rejectionReason: "写真不足 원문", reviewedAt: null, attachments: [],
          })
        },
      })
      assert.ok(html.includes("写真不足 원문"))
      assert.ok(html.includes(ja ? "報告の再提出" : "보고 재제출"))
      assert.ok(html.includes('data-deadline="overdue"'))
    })

    test("報告の取得に失敗したときは「報告なし」と表示しない", async () => {
      await i18n.changeLanguage(language)
      const html = render(h(AssignmentDetailPage), {
        path: "/assignments/10", routePath: "/assignments/:assignmentId",
        seed: client => {
          seedDetail(client)
          seedError(client, reportScope.historyKey("10", 0), 403)
        },
      })
      assert.ok(html.includes('role="alert"'))
      assert.ok(!html.includes(ja ? "まだ報告はありません。" : "아직 보고가 없습니다."))
      assert.ok(!html.includes("報告 원문"))
    })

    test("報告が 0 件なら空の案内を表示し、割当済みでは報告 API を使わず未提出を案内する", async () => {
      await i18n.changeLanguage(language)
      const empty = render(h(AssignmentDetailPage), {
        path: "/assignments/10", routePath: "/assignments/:assignmentId",
        seed: client => {
          seedDetail(client, { ...detail, status: "IN_REVIEW" })
          client.setQueryData(reportScope.historyKey("10", 0), { items: [], page: 0, size: 10, totalElements: 0, totalPages: 0 })
        },
      })
      assert.ok(empty.includes(ja ? "まだ報告はありません。" : "아직 보고가 없습니다."))
      const assigned = render(h(AssignmentDetailPage), {
        path: "/assignments/10", routePath: "/assignments/:assignmentId",
        seed: client => seedDetail(client, { ...detail, status: "ASSIGNED", canSubmit: true }),
      })
      assert.ok(assigned.includes(ja ? "まだ報告は提出されていません。" : "아직 제출된 보고가 없습니다."))
      assert.ok(!assigned.includes(ja ? "報告履歴" : "보고 이력"))
      assert.ok(assigned.includes(ja ? "担当者を変更" : "담당자 변경"), "既存の担当変更フォームは残す")
    })
  })

  describe(`${language} 報告履歴`, () => {
    test("2 ページ目以降には最新を付けず、ページ移動を残す", async () => {
      await i18n.changeLanguage(language)
      const page0 = render(h(ReportHistory, { scope: reportScope, assignmentId: "10" }), {
        seed: client => client.setQueryData(reportScope.historyKey("10", 0), {
          items: [{ id: "40", revisionNo: 12, status: "SUBMITTED", submittedAt: "2026-12-21T05:23:00Z" }],
          page: 0, size: 10, totalElements: 12, totalPages: 2,
        }),
      })
      assert.ok(page0.includes(ja ? "第12版" : "12차 보고"))
      assert.ok(page0.includes(ja ? "提出済み" : "제출 완료"))
      assert.ok(page0.includes("1 / 2"))
      assert.ok(page0.includes('aria-expanded="false"'))
      assert.ok(page0.includes(ja ? ">閲覧可能な最新</span>" : ">열람 가능한 최신</span>"))
      assert.ok(!page0.includes("#40"), "内部の報告 ID を見出しに出さない")
    })

    test("OWN_ONLY の履歴（本人の報告だけ）でも割当全体の最新とは表示せず「閲覧可能な最新」とする", async () => {
      await i18n.changeLanguage(language)
      // 他の提出者の第2版はサーバーが返さない。本人の第1版だけが閲覧範囲の最新になる
      const html = render(h(ReportHistory, { scope: reportScope, assignmentId: "10" }), {
        seed: client => client.setQueryData(reportScope.historyKey("10", 0), {
          items: [{ id: "31", revisionNo: 1, status: "REJECTED", submittedAt: "2026-12-21T05:15:00Z" }],
          page: 0, size: 10, totalElements: 1, totalPages: 1,
        }),
      })
      assert.ok(html.includes(ja ? ">閲覧可能な最新</span>" : ">열람 가능한 최신</span>"))
      assert.doesNotMatch(html, ja ? />最新<\/span>/ : />최신<\/span>/)
      assert.ok(html.includes(ja ? "第1版" : "1차 보고"))
    })
  })

  describe(`${language} 承認待ちの店舗選択`, () => {
    const queue = (seed, outlet = context) => {
      const scope = reportQueryScope(outlet)
      return render(h(ReportReviewQueue, { scope, context: outlet }), { seed, outlet })
    }
    const branch = (id, name) => ({ id, name, address: null, status: "ACTIVE" })
    const allOption = `<option value="" selected="">${ja ? "担当するすべての店舗" : "담당하는 모든 지점"}</option>`
    const scopeNotice = ja ? "店舗ごとの承認権限を確認できないため" : "지점별 승인 권한을 확인할 수 없어"
    const seedRole = (client, role, tenantId = "7") => client.setQueryData(myTenantsKey, [
      { tenantId, name: "会社", membershipId: "50", role },
      { tenantId: tenantId === "7" ? "8" : "7", name: "別会社", membershipId: "51", role: role === "HQ_ADMIN" ? "MEMBER" : "HQ_ADMIN" },
    ])

    test("HQ_ADMIN で店舗が 1 件なら初期選択し、店舗 ID の入力欄を出さない", async () => {
      await i18n.changeLanguage(language)
      const html = queue(client => {
        seedRole(client, "HQ_ADMIN")
        client.setQueryData(branchKey(context), [branch("21", "新宿店")])
      })
      assert.ok(html.includes('<option value="21" selected="">新宿店</option>'))
      assert.doesNotMatch(html, /inputMode|<input/)
      assert.ok(html.includes(ja ? "検索" : "검색"))
      assert.ok(!html.includes(scopeNotice))
    })

    test("HQ_ADMIN で複数店舗なら「すべての担当店舗」を初期値にし、店舗名で選べる", async () => {
      await i18n.changeLanguage(language)
      const html = queue(client => {
        seedRole(client, "HQ_ADMIN")
        client.setQueryData(branchKey(context), [branch("21", "新宿店"), branch("22", "渋谷店")])
      })
      assert.ok(html.includes(allOption))
      assert.ok(html.includes('<option value="22">渋谷店</option>'))
    })

    // GET /branches は MEMBER の所属店舗（MANAGER・STAFF の両方）を返すが、店舗ごとの役割は返さない。
    // MANAGER と STAFF を併せ持つ利用者も含め、個別の店舗を選択肢に出さず branchId なしの検索だけにする
    test("MEMBER（店舗 MANAGER・STAFF・両方）には個別の店舗を出さず、branchId なしの検索だけを案内する", async () => {
      await i18n.changeLanguage(language)
      const html = queue(client => {
        seedRole(client, "MEMBER")
        client.setQueryData(branchKey(context), [branch("21", "MANAGERの店舗"), branch("22", "STAFFの店舗")])
      })
      assert.ok(!html.includes("MANAGERの店舗"))
      assert.ok(!html.includes("STAFFの店舗"))
      assert.equal(html.match(/<option /g).length, 1)
      assert.ok(html.includes(allOption))
      assert.ok(html.includes(scopeNotice))
      assert.ok(html.includes(ja ? "検索" : "검색"), "承認待ちの検索自体は使える")
    })

    test("役割の取得前・取得失敗では個別の店舗を出さない", async () => {
      await i18n.changeLanguage(language)
      const pending = queue(client => client.setQueryData(branchKey(context), [branch("21", "新宿店")]))
      const failed = queue(client => {
        seedError(client, myTenantsKey, 500)
        client.setQueryData(branchKey(context), [branch("21", "新宿店")])
      })
      for (const html of [pending, failed]) {
        assert.ok(!html.includes("新宿店"))
        assert.ok(html.includes(allOption))
      }
    })

    test("HQ_ADMIN で店舗がない・取得に失敗した場合は案内し、店舗を指定しない検索は残す", async () => {
      await i18n.changeLanguage(language)
      const empty = queue(client => {
        seedRole(client, "HQ_ADMIN")
        client.setQueryData(branchKey(context), [])
      })
      assert.ok(empty.includes(ja ? "選択できる店舗がありません。" : "선택할 수 있는 지점이 없습니다."))
      const failed = queue(client => {
        seedRole(client, "HQ_ADMIN")
        seedError(client, branchKey(context), 500)
      })
      assert.ok(failed.includes(ja ? "店舗一覧を取得できませんでした。" : "지점 목록을 불러오지 못했습니다."))
      for (const html of [empty, failed]) assert.ok(html.includes(allOption))
    })

    test("会社を切り替えた後は、前の会社の役割と店舗一覧を使わない", async () => {
      await i18n.changeLanguage(language)
      const other = { userId: "3", tenantId: "8" }
      // 会社 7 では HQ_ADMIN、会社 8 では MEMBER
      const html = queue(client => {
        seedRole(client, "HQ_ADMIN")
        client.setQueryData(branchKey(context), [branch("21", "新宿店")])
      }, other)
      assert.ok(!html.includes("新宿店"))
      assert.ok(html.includes(scopeNotice))
      // 会社 8 で HQ_ADMIN でも、会社 7 の店舗一覧は表示しない
      const hq = queue(client => {
        seedRole(client, "HQ_ADMIN", "8")
        client.setQueryData(branchKey(context), [branch("21", "新宿店")])
      }, other)
      assert.ok(!hq.includes("新宿店"))
    })
  })
}

describe("承認待ちで店舗を個別に選べる役割", () => {
  test("現在の会社が HQ_ADMIN のときだけ all、それ以外・不明は unscoped", () => {
    const tenants = [{ tenantId: "7", role: "HQ_ADMIN" }, { tenantId: "8", role: "MEMBER" }]
    assert.equal(reviewableBranchMode(tenants, "7"), "all")
    assert.equal(reviewableBranchMode(tenants, 7), "all")
    assert.equal(reviewableBranchMode(tenants, "8"), "unscoped")
    assert.equal(reviewableBranchMode(tenants, "9"), "unscoped")
    for (const invalid of [undefined, null, {}, "HQ_ADMIN"]) assert.equal(reviewableBranchMode(invalid, "7"), "unscoped")
    assert.equal(reviewableBranchMode(tenants, null), "unscoped")
  })
})

describe("既存の契約を保つ", () => {
  test("承認待ち一覧は既存の branchId 送信・検索ボタン・ページ初期化を使い、店舗一覧は会社ごとのキーで取得する", () => {
    const queue = read("features/reports/components/ReportReviewQueue.jsx")
    assert.match(queue, /branchId: branchId \|\| undefined,/)
    assert.match(queue, /setBranchId\(inputBranchId\)\s*\n\s*setPage\(0\)/)
    assert.match(queue, /const branchOptions = activeBranchOptions\(protectedApi, context\)/)
    // 店舗一覧は HQ_ADMIN と確認できたときだけ取得する
    assert.match(queue, /enabled: branchOptions\.enabled && reviewAllBranches/)
    assert.match(queue, /useQuery\(myTenantsQueryOptions\(protectedApi, context\?\.userId\)\)/)
    // 店舗ごとの権限を探るための /memberships 呼び出しや JWT の解析をしない
    assert.doesNotMatch(queue, /memberships|jwt|atob|accessToken/i)
    // 一覧にない店舗 ID は送らない
    assert.match(queue, /branchName\(inputBranchId\) === null/)
    assert.deepEqual(branchKey(context), ["organization", "branchOptions", "3", "7"])
    assert.notDeepEqual(branchKey(context), branchKey({ userId: "3", tenantId: "8" }))
  })

  test("画像は既存の認証付き取得（Blob）だけで表示し、URL にトークンを含めない", () => {
    const detail = read("features/reports/components/ReportDetail.jsx")
    assert.match(detail, /getAttachmentContent\(attachment\.id, signal\)/)
    assert.match(detail, /URL\.createObjectURL\(query\.data\)/)
    assert.doesNotMatch(detail, /token|access_token|Authorization/i)
  })

  test("割当詳細の報告は既存の報告スコープと報告がある状態のときだけ取得する", () => {
    const page = read("features/task/pages/AssignmentDetailPage.jsx")
    assert.match(page, /const hasReports = reportHistoryPath\(assignment\) !== null/)
    assert.match(page, /<AssignmentReportSection context=\{context\} assignmentId=\{assignment\.id\} \/>/)
    const section = read("features/reports/components/AssignmentReportSection.jsx")
    assert.match(section, /const scope = reportQueryScope\(context\)\s*\n\s*if \(!scope\.ready\) return null/)
  })
})
